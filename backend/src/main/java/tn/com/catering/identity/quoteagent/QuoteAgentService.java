package tn.com.catering.identity.quoteagent;

import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;
import tn.com.catering.identity.aiimport.PriceListRowRepository;
import tn.com.catering.identity.common.ApiException;
import tn.com.catering.identity.entities.Quote;
import tn.com.catering.identity.entities.QuoteDraftStatus;
import tn.com.catering.identity.entities.QuoteLine;
import tn.com.catering.identity.entities.QuoteStatus;
import tn.com.catering.identity.quoteagent.mail.Mailer;
import tn.com.catering.identity.repositories.QuoteRepository;

/**
 * The quote agent: when a demande de devis arrives it prices the lines from the
 * price lists, writes the answer and tells the team a draft is waiting. Nothing
 * reaches the client until an administrator has read the draft, corrected it
 * if needed, and clicked send.
 */
@Service
public class QuoteAgentService {

    private static final Logger log = LoggerFactory.getLogger(QuoteAgentService.class);

    private final QuoteRepository quotes;
    private final QuoteAgentSettingsRepository settingsRepo;
    private final PriceListRowRepository priceRows;
    private final QuoteLinePricer pricer;
    private final QuoteDraftComposer composer;
    private final Mailer mailer;
    private final QuoteAgentEnvironment env;
    private final QuoteDocumentRepository documents;
    private final QuotePdfRenderer renderer;
    private final QuoteActionTokens links;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "quote-agent");
        thread.setDaemon(true);
        return thread;
    });

    public QuoteAgentService(QuoteRepository quotes, QuoteAgentSettingsRepository settingsRepo,
                             PriceListRowRepository priceRows, QuoteLinePricer pricer, QuoteDraftComposer composer,
                             Mailer mailer, QuoteAgentEnvironment env, QuoteDocumentRepository documents,
                             QuotePdfRenderer renderer, QuoteActionTokens links,
                             org.springframework.context.ApplicationEventPublisher events,
                             PlatformTransactionManager transactions) {
        this.quotes = quotes;
        this.settingsRepo = settingsRepo;
        this.priceRows = priceRows;
        this.pricer = pricer;
        this.composer = composer;
        this.mailer = mailer;
        this.env = env;
        this.documents = documents;
        this.renderer = renderer;
        this.links = links;
        this.events = events;
        this.tx = new TransactionTemplate(transactions);
        // Each step commits on its own. After the submitting transaction has
        // committed, its synchronisation is still bound to the thread, and
        // joining it would silently write nothing.
        this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    // ---------------------------------------------------------------- settings

    public QuoteAgentSettings settings() {
        return settingsRepo.findById(QuoteAgentSettings.SINGLETON)
                .orElseGet(() -> settingsRepo.save(new QuoteAgentSettings()));
    }

    public QuoteAgentSettings updateSettings(QuoteAgentDtos.SettingsRequest request) {
        return tx.execute(status -> {
            QuoteAgentSettings settings = settings();
            settings.setEnabled(request.enabled());
            settings.setNotifyEmails(cleanEmails(request.notifyEmails()));
            settings.setSenderName(blankTo(request.senderName(), "Société Ferid Khemakhem"));
            settings.setReplyTo(blankTo(request.replyTo(), null));
            settings.setSignature(blankTo(request.signature(), null));
            settings.setInstructions(blankTo(request.instructions(), null));
            settings.setValidityDays(request.validityDays());
            settings.setVatRate(request.vatRate());
            settings.setModel(blankTo(request.model(), null));
            settings.setUpdatedAt(Instant.now());
            return settingsRepo.save(settings);
        });
    }

    public QuoteAgentDtos.StatusResponse status() {
        return new QuoteAgentDtos.StatusResponse(
                env.aiConfigured(),
                effectiveModel(settings()),
                mailer.transport(),
                mailer.deliversForReal(),
                mailer.from(),
                priceRows.count());
    }

    public void sendTest(String to) {
        if (!mailer.deliversForReal()) {
            throw new ApiException(HttpStatus.CONFLICT, "mail_not_configured",
                    "Aucun service d'envoi d'e-mails n'est configuré sur le serveur : rien n'a été envoyé.");
        }
        QuoteAgentSettings settings = settings();
        String text = "Ceci est un e-mail de test de l'agent devis.\n\nSi vous le lisez, l'envoi fonctionne ("
                + mailer.transport() + ").";
        deliver(List.of(to), settings, "Test de l'agent devis — " + settings.getSenderName(), text);
    }

    // ------------------------------------------------------------- the drafts

    /** A new demande: drafted after the commit, off the request thread unless tests ask otherwise. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSubmitted(QuoteSubmittedEvent event) {
        if (env.async()) worker.submit(() -> draftAndNotify(event.quoteId()));
        else draftAndNotify(event.quoteId());
    }

    void draftAndNotify(UUID quoteId) {
        try {
            QuoteAgentSettings settings = settings();
            if (!settings.isEnabled()) return;
            draft(quoteId, settings);
            notifyTeam(quoteId, settings);
            // Telegram, and any other alert, listens for this.
            events.publishEvent(new QuoteDraftedEvent(quoteId));
        } catch (Exception unexpected) {
            log.error("Quote agent failed on quote {}", quoteId, unexpected);
        }
    }

    /** Prices and writes the draft again, for example after the price lists or the settings changed. */
    public Quote regenerate(UUID quoteId) {
        Quote quote = requireQuote(quoteId);
        if (quote.getDraftStatus() == QuoteDraftStatus.SENT) {
            throw new ApiException(HttpStatus.CONFLICT, "draft_sent", "Ce devis a déjà été envoyé au client.");
        }
        return draft(quoteId, settings());
    }

    private Quote draft(UUID quoteId, QuoteAgentSettings settings) {
        tx.executeWithoutResult(status -> {
            Quote quote = requireQuote(quoteId);
            quote.setDraftStatus(QuoteDraftStatus.PENDING);
            quote.setDraftError(null);
            // The lines are priced again: an earlier devis PDF no longer matches them.
            documents.findById(quoteId).ifPresent(documents::delete);
        });
        return tx.execute(status -> {
            Quote quote = requireQuote(quoteId);
            try {
                String model = effectiveModel(settings);
                pricer.price(quote);
                // The devis PDF is drawn at once with the default terms, so the
                // e-mail (and the Telegram alert) can carry it; the
                // administrator can still correct it and draw it again.
                boolean attached = storeDocument(quote, settings, new QuotePdfRenderer.Terms(
                        settings.getVatRate() == null ? BigDecimal.ZERO : settings.getVatRate(),
                        settings.getValidityDays(), null));
                QuoteDraftComposer.Draft draft = attached
                        ? composer.composeForAttachment(quote, settings, model)
                        : composer.compose(quote, settings, model);
                quote.setDraftSubject(draft.subject());
                quote.setDraftBody(draft.body());
                quote.setDraftError(draft.warning());
                quote.setDraftStatus(QuoteDraftStatus.READY);
            } catch (RuntimeException error) {
                log.warn("Quote agent could not draft {}: {}", quote.getReference(), error.getMessage());
                quote.setDraftStatus(QuoteDraftStatus.FAILED);
                quote.setDraftError(truncate(error.getMessage(), 480));
            }
            quote.setDraftGeneratedAt(Instant.now());
            return quotes.save(quote);
        });
    }

    public Quote saveDraft(UUID quoteId, QuoteAgentDtos.DraftRequest request) {
        return tx.execute(status -> {
            Quote quote = requireQuote(quoteId);
            if (quote.getDraftStatus() == QuoteDraftStatus.SENT) {
                throw new ApiException(HttpStatus.CONFLICT, "draft_sent", "Ce devis a déjà été envoyé au client.");
            }
            quote.setDraftSubject(request.subject().strip());
            quote.setDraftBody(request.body().strip());
            quote.setDraftStatus(QuoteDraftStatus.READY);
            return quotes.save(quote);
        });
    }

    /** The administrator's approval: the e-mail leaves for the client and the demande is answered. */
    public Quote send(UUID quoteId, QuoteAgentDtos.DraftRequest request) {
        if (!mailer.deliversForReal()) {
            throw new ApiException(HttpStatus.CONFLICT, "mail_not_configured",
                    "Aucun service d'envoi d'e-mails n'est configuré sur le serveur : rien n'a été envoyé.");
        }
        Quote saved = saveDraft(quoteId, request);
        QuoteAgentSettings settings = settings();
        List<Mailer.Attachment> files = documents.findById(quoteId)
                .map(doc -> List.of(new Mailer.Attachment(doc.getFileName(), "application/pdf", doc.getPdf())))
                .orElse(List.of());
        try {
            deliver(List.of(saved.getContactEmail()), settings, saved.getDraftSubject(), saved.getDraftBody(), files);
        } catch (Mailer.MailException error) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "mail_failed", error.getMessage());
        }
        return tx.execute(status -> {
            Quote quote = requireQuote(quoteId);
            quote.setDraftStatus(QuoteDraftStatus.SENT);
            quote.setSentAt(Instant.now());
            quote.setSentTo(quote.getContactEmail());
            if (quote.getStatus() != QuoteStatus.CLOSED) quote.setStatus(QuoteStatus.ANSWERED);
            return quotes.save(quote);
        });
    }

    // ------------------------------------------------------------ devis PDF

    /** The devis as it stands: its lines, its terms, and the PDF made from them, if any. */
    public QuoteAgentDtos.DevisResponse devis(UUID quoteId) {
        return tx.execute(status -> devisResponse(requireQuote(quoteId), documents.findById(quoteId).orElse(null)));
    }

    public QuoteAgentDtos.DraftResponse draftResponse(Quote quote) {
        return QuoteAgentDtos.DraftResponse.of(quote, documents.findById(quote.getId()).orElse(null));
    }

    /**
     * The administrator's corrections (wording, quantities, prices, terms),
     * saved on the demande; then the devis PDF is drawn from them and the
     * e-mail rewritten to present it as an attachment.
     */
    public QuoteAgentDtos.DevisResponse generatePdf(UUID quoteId, QuoteAgentDtos.DevisRequest request) {
        QuoteAgentSettings settings = settings();
        tx.executeWithoutResult(status -> {
            Quote quote = requireQuote(quoteId);
            if (quote.getDraftStatus() == QuoteDraftStatus.SENT) {
                throw new ApiException(HttpStatus.CONFLICT, "draft_sent", "Ce devis a déjà été envoyé au client.");
            }
            for (QuoteAgentDtos.DevisLineRequest edit : request.lines()) {
                QuoteLine line = quote.getLines().stream().filter(l -> l.getId().equals(edit.id())).findFirst()
                        .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "line_unknown",
                                "Une ligne du devis est introuvable : rechargez la page."));
                line.adminEdit(edit.name().strip(), edit.quantity(), edit.unitPrice());
            }
            quote.recomputeTotal();
            BigDecimal discount = request.discountRate() != null ? request.discountRate()
                    : documents.findById(quoteId).map(QuoteDocument::getDiscountRate).orElse(BigDecimal.ZERO);
            QuotePdfRenderer.Terms terms = new QuotePdfRenderer.Terms(request.vatRate(), request.validityDays(),
                    request.notes() == null || request.notes().isBlank() ? null : request.notes().strip(), discount);
            if (!storeDocument(quote, settings, terms)) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "pdf_failed", "Le PDF n'a pas pu être créé.");
            }
            quotes.save(quote);
        });
        if (Boolean.FALSE.equals(request.rewriteEmail())) return devis(quoteId);
        // The e-mail now presents the attachment; the administrator can still edit it.
        tx.executeWithoutResult(status -> {
            Quote quote = requireQuote(quoteId);
            QuoteDraftComposer.Draft draft = composer.composeForAttachment(quote, settings, effectiveModel(settings));
            if (quote.getDraftSubject() == null || quote.getDraftSubject().isBlank()) quote.setDraftSubject(draft.subject());
            quote.setDraftBody(draft.body());
            quote.setDraftError(draft.warning());
            quote.setDraftStatus(QuoteDraftStatus.READY);
            if (quote.getDraftGeneratedAt() == null) quote.setDraftGeneratedAt(Instant.now());
            quotes.save(quote);
        });
        return devis(quoteId);
    }

    /** Draws the PDF of the quote as it stands and keeps it; false when it could not be drawn. */
    private boolean storeDocument(Quote quote, QuoteAgentSettings settings, QuotePdfRenderer.Terms terms) {
        byte[] pdf;
        try {
            pdf = renderer.render(quote, settings, terms);
        } catch (java.io.IOException | RuntimeException error) {
            log.warn("Devis PDF of {} could not be drawn: {}", quote.getReference(), error.getMessage());
            return false;
        }
        QuoteDocument document = documents.findById(quote.getId()).orElseGet(() -> new QuoteDocument(quote.getId()));
        document.update(QuotePdfRenderer.fileName(quote), pdf, terms.vatRate(), terms.validityDays(), terms.notes(),
                terms.discountRate());
        documents.save(document);
        return true;
    }

    public QuoteDocument pdf(UUID quoteId) {
        return documents.findById(quoteId).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "pdf_missing", "Aucun PDF n'a encore été généré pour ce devis."));
    }

    private QuoteAgentDtos.DevisResponse devisResponse(Quote quote, QuoteDocument document) {
        QuoteAgentSettings settings = settings();
        BigDecimal rate = document != null ? document.getVatRate()
                : settings.getVatRate() == null ? BigDecimal.ZERO : settings.getVatRate();
        int validity = document != null ? document.getValidityDays() : settings.getValidityDays();
        DevisTotals totals = DevisTotals.of(quote.getTotalAmount(),
                document == null ? BigDecimal.ZERO : document.getDiscountRate(), rate);
        List<QuoteAgentDtos.DevisLine> lines = quote.getLines().stream().map(l -> new QuoteAgentDtos.DevisLine(
                l.getId(), l.getProductName(), l.getFormatValue(), l.getQuantity(), l.getPackQuantity(),
                l.getUnitLabel(), l.getUnitPrice(), l.getLineTotal(), l.getPriceSource())).toList();
        return new QuoteAgentDtos.DevisResponse(quote.getId(), quote.getReference(), lines, rate, validity,
                document == null ? null : document.getNotes(), totals.net(), totals.vat(), totals.ttc(),
                quote.isHasUnpricedLines(),
                document == null ? null : document.getFileName(), document == null ? null : document.getGeneratedAt(),
                quote.getDraftStatus() == QuoteDraftStatus.SENT, totals.gross(), totals.discountRate(),
                totals.discount());
    }

    // ---------------------------------------------------------------- helpers

    /**
     * The team's e-mail: the demande, its priced lines and totals, the e-mail
     * ready for the client, the devis PDF attached, and the buttons that send
     * it from the site or open it in the back office.
     */
    private void notifyTeam(UUID quoteId, QuoteAgentSettings settings) {
        List<String> team = splitEmails(settings.getNotifyEmails());
        if (team.isEmpty()) return;
        record Prepared(QuoteTeamMail.Content content, List<Mailer.Attachment> files) {}
        // Read inside a transaction: the message lists the lines.
        Prepared prepared = tx.execute(status -> {
            Quote quote = requireQuote(quoteId);
            QuoteDocument document = documents.findById(quoteId).orElse(null);
            QuoteTeamMail.Content content = QuoteTeamMail.compose(quote, devisResponse(quote, document),
                    actionUrl(quoteId), adminUrl(quoteId));
            List<Mailer.Attachment> files = document == null ? List.of()
                    : List.of(new Mailer.Attachment(document.getFileName(), "application/pdf", document.getPdf()));
            return new Prepared(content, files);
        });
        try {
            mailer.send(new Mailer.OutgoingMail(team, settings.getSenderName(), settings.getReplyTo(),
                    prepared.content().subject(), prepared.content().text(), prepared.content().html(), prepared.files()));
        } catch (Mailer.MailException error) {
            log.warn("Team notification for {} failed: {}", prepared.content().subject(), error.getMessage());
        }
    }

    /** The page of the site that sends this devis, reached from the team's e-mail; null without a secret. */
    private String actionUrl(UUID quoteId) {
        return links.available() ? env.publicUrl() + "/fr/devis/" + links.issue(quoteId) : null;
    }

    private String adminUrl(UUID quoteId) {
        return env.publicUrl() + "/fr/admin/quotes?open=" + quoteId;
    }

    // ------------------------------------------------- the e-mail's buttons

    /** The demande a link of the team's e-mail opens; 404 for a wrong or expired link. */
    public UUID quoteForLink(String token) {
        return links.verify(token, Instant.now()).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "link_invalid", "Ce lien n'est pas valide ou a expiré. Ouvrez le devis dans l'administration."));
    }

    /** The demande as the link shows it. */
    public QuoteAgentDtos.ActionView actionView(UUID quoteId) {
        return tx.execute(status -> {
            Quote quote = requireQuote(quoteId);
            QuoteAgentDtos.DevisResponse devis = devisResponse(quote, documents.findById(quoteId).orElse(null));
            String blocked = blockedReason(quote, devis);
            return new QuoteAgentDtos.ActionView(quote.getId(), quote.getReference(), quote.getCreatedAt(),
                    quote.getCompanyName(), quote.getTaxId(), quote.getContactName(), quote.getContactEmail(),
                    quote.getContactPhone(),
                    quote.getDeliveryCity(), quote.getMessage(), devis, quote.getDraftStatus(), quote.getDraftSubject(),
                    quote.getDraftBody(), quote.getSentAt(), quote.getSentTo(), blocked == null, blocked,
                    adminUrl(quoteId));
        });
    }

    /** The click on "Envoyer au client": the devis leaves as it stands, once. */
    public QuoteAgentDtos.ActionView sendFromLink(UUID quoteId) {
        QuoteAgentDtos.ActionView view = actionView(quoteId);
        if (!view.canSend()) {
            throw new ApiException(HttpStatus.CONFLICT, "cannot_send", view.blockedReason());
        }
        send(quoteId, new QuoteAgentDtos.DraftRequest(view.subject(), view.body()));
        return actionView(quoteId);
    }

    /** Why the devis cannot leave from the link, or null when it can. */
    private String blockedReason(Quote quote, QuoteAgentDtos.DevisResponse devis) {
        if (quote.getDraftStatus() == QuoteDraftStatus.SENT) {
            return "Ce devis a déjà été envoyé" + (quote.getSentTo() == null ? "." : " à " + quote.getSentTo() + ".");
        }
        if (quote.getDraftStatus() != QuoteDraftStatus.READY || quote.getDraftSubject() == null
                || quote.getDraftSubject().isBlank() || quote.getDraftBody() == null || quote.getDraftBody().isBlank()) {
            return "La réponse n'est pas encore prête : ouvrez le devis dans l'administration.";
        }
        if (devis.hasUnpricedLines()) {
            return "Certains prix sont à confirmer : complétez-les dans l'administration avant d'envoyer.";
        }
        if (devis.pdfFile() == null) {
            return "Le PDF du devis n'a pas pu être créé : ouvrez le devis dans l'administration.";
        }
        if (!mailer.deliversForReal()) {
            return "Aucun service d'envoi d'e-mails n'est configuré sur le serveur.";
        }
        return null;
    }

    private void deliver(List<String> to, QuoteAgentSettings settings, String subject, String text) {
        deliver(to, settings, subject, text, List.of());
    }

    private void deliver(List<String> to, QuoteAgentSettings settings, String subject, String text,
                         List<Mailer.Attachment> files) {
        String html = "<div style=\"font-family:Arial,Helvetica,sans-serif;font-size:15px;line-height:1.55;color:#1d2a24\">"
                + HtmlUtils.htmlEscape(text).replace("\n", "<br>") + "</div>";
        mailer.send(new Mailer.OutgoingMail(to, settings.getSenderName(), settings.getReplyTo(), subject, text, html, files));
    }

    /** The model the agent writes with: the back office's choice, else the server's default. */
    public String currentModel() {
        return effectiveModel(settings());
    }

    public boolean aiConfigured() {
        return env.aiConfigured();
    }

    private String effectiveModel(QuoteAgentSettings settings) {
        return settings.getModel() == null || settings.getModel().isBlank() ? env.model() : settings.getModel();
    }

    private Quote requireQuote(UUID id) {
        return quotes.findById(id).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "quote_not_found", "Devis introuvable."));
    }

    static List<String> splitEmails(String value) {
        if (value == null || value.isBlank()) return List.of();
        return Arrays.stream(value.split("[,;\\s]+")).map(String::strip).filter(s -> s.contains("@")).distinct().toList();
    }

    private static String cleanEmails(String value) {
        List<String> emails = splitEmails(value);
        return emails.isEmpty() ? null : String.join(", ", emails);
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }

    private static String truncate(String value, int max) {
        if (value == null) return "Erreur inconnue.";
        return value.length() > max ? value.substring(0, max) + "…" : value;
    }
}
