package tn.com.catering.identity.quoteagent.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tn.com.catering.identity.common.ApiException;
import tn.com.catering.identity.entities.Quote;
import tn.com.catering.identity.entities.QuoteDraftStatus;
import tn.com.catering.identity.quoteagent.QuoteAgentDtos;
import tn.com.catering.identity.quoteagent.QuoteAgentEnvironment;
import tn.com.catering.identity.quoteagent.QuoteAgentService;
import tn.com.catering.identity.quoteagent.QuoteDocument;
import tn.com.catering.identity.quoteagent.QuoteDraftedEvent;
import tn.com.catering.identity.quoteagent.mail.SecretCipher;
import tn.com.catering.identity.repositories.QuoteRepository;

/**
 * The quote agent on Telegram. When a demande arrives, every linked
 * administrator receives a summary, the e-mail the agent wrote and the devis
 * PDF, with two buttons: send it to the client, or change it. A change is
 * typed in plain words; the bot draws the PDF again and shows it.
 *
 * <p>Telegram reaches the server through a webhook when the server has a
 * public address (TELEGRAM_WEBHOOK_BASE_URL); otherwise, on a computer, the
 * server asks Telegram for news every few seconds (long polling).
 */
@Service
public class TelegramService {

    private static final Logger log = LoggerFactory.getLogger(TelegramService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long LINK_CODE_MINUTES = 15;
    private static final String HELP = """
            Commandes :
            /edit — modifier le dernier devis reçu (ou /edit DEV-2026-0007)
            /annuler — arrêter la modification en cours
            /aide — cette aide

            Pour modifier, écrivez simplement, par exemple :
            « ligne 2 à 15,500 », « la moutarde : 3 lots », « combinaison à confirmer »,
            « TVA 7 », « validité 30 jours », « note : livraison offerte »,
            « e-mail : plus court et plus chaleureux ».""";

    public record Status(boolean configured, String botUsername, String mode, List<LinkedChat> chats) {}

    public record LinkedChat(long chatId, String name, Instant linkedAt) {}

    public record LinkCode(String code, String url, Instant expiresAt) {}

    private final TelegramBotSettingsRepository bots;
    private final TelegramChatRepository chats;
    private final TelegramClient client;
    private final TelegramEditor editor;
    private final SecretCipher cipher;
    private final QuoteAgentService agent;
    private final QuoteRepository quotes;
    private final QuoteAgentEnvironment env;
    private final TransactionTemplate tx;
    private final String webhookBaseUrl;
    private final boolean pollingAllowed;

    private final Map<String, Instant> linkCodes = new ConcurrentHashMap<>();
    private final ExecutorService handlers = Executors.newSingleThreadExecutor(daemon("telegram-handler"));
    private volatile Thread poller;
    private volatile boolean stopping;

    public TelegramService(TelegramBotSettingsRepository bots, TelegramChatRepository chats, TelegramClient client,
                           TelegramEditor editor, SecretCipher cipher, QuoteAgentService agent, QuoteRepository quotes,
                           QuoteAgentEnvironment env, PlatformTransactionManager transactions,
                           @Value("${app.telegram.webhook-base-url:}") String webhookBaseUrl,
                           @Value("${app.telegram.polling:true}") boolean pollingAllowed) {
        this.bots = bots;
        this.chats = chats;
        this.client = client;
        this.editor = editor;
        this.cipher = cipher;
        this.agent = agent;
        this.quotes = quotes;
        this.env = env;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.webhookBaseUrl = webhookBaseUrl == null ? "" : webhookBaseUrl.trim().replaceAll("/+$", "");
        this.pollingAllowed = pollingAllowed;
    }

    // ------------------------------------------------------------ back office

    public Status status() {
        Optional<TelegramBotSettings> bot = bots.findById(TelegramBotSettings.SINGLETON);
        List<LinkedChat> linked = chats.findAllByOrderByLinkedAtAsc().stream()
                .map(c -> new LinkedChat(c.getChatId(), c.getDisplayName(), c.getLinkedAt())).toList();
        return new Status(bot.isPresent(), bot.map(TelegramBotSettings::getBotUsername).orElse(null),
                webhookMode() ? "webhook" : "polling", linked);
    }

    /** Checks the token with Telegram, keeps it encrypted, and starts listening. */
    public Status saveToken(String rawToken) {
        if (!cipher.available()) {
            throw new ApiException(HttpStatus.CONFLICT, "mail_secret_missing",
                    "Le serveur n'a pas de clé de chiffrement (MAIL_SECRET_KEY ou APP_JWT_SECRET).");
        }
        String token = rawToken.strip();
        if (!token.matches("\\d{5,15}:[A-Za-z0-9_-]{30,60}")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "telegram_token_invalid",
                    "Ce n'est pas un code de bot Telegram : il ressemble à 123456789:AAH…, donné par @BotFather.");
        }
        String username;
        try {
            username = client.getMe(token);
        } catch (TelegramClient.TelegramException error) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "telegram_token_refused", error.getMessage());
        }
        Optional<TelegramBotSettings> previous = bots.findById(TelegramBotSettings.SINGLETON);
        boolean sameBot = previous.isPresent() && username.equalsIgnoreCase(previous.get().getBotUsername());
        TelegramBotSettings bot = previous.orElseGet(TelegramBotSettings::new);
        bot.setTokenCipher(cipher.encrypt(token));
        bot.setBotUsername(username);
        bot.setWebhookSecret(HexFormat.of().formatHex(randomBytes(24)));
        bot.setUpdatedAt(Instant.now());
        bots.save(bot);
        // Another bot cannot write to the phones linked to the old one.
        if (!sameBot) chats.deleteAll();
        listen(token, bot.getWebhookSecret());
        return status();
    }

    public void removeBot() {
        token().ifPresent(token -> {
            try {
                client.deleteWebhook(token);
            } catch (TelegramClient.TelegramException ignored) {
                // The bot may already be gone.
            }
        });
        stopPolling();
        chats.deleteAll();
        bots.deleteAll();
    }

    /** A one-time code for /start: whoever sends it to the bot within 15 minutes is linked. */
    public LinkCode linkCode() {
        TelegramBotSettings bot = bots.findById(TelegramBotSettings.SINGLETON).orElseThrow(() ->
                new ApiException(HttpStatus.CONFLICT, "telegram_not_configured", "Ajoutez d'abord le bot Telegram."));
        linkCodes.entrySet().removeIf(entry -> entry.getValue().isBefore(Instant.now()));
        String code = HexFormat.of().formatHex(randomBytes(6)).toUpperCase();
        Instant expires = Instant.now().plusSeconds(LINK_CODE_MINUTES * 60);
        linkCodes.put(code, expires);
        return new LinkCode(code, "https://t.me/" + bot.getBotUsername() + "?start=" + code, expires);
    }

    public void unlink(long chatId) {
        chats.deleteById(chatId);
    }

    public void sendTest(long chatId) {
        requireLinked(chatId);
        String token = token().orElseThrow();
        try {
            client.sendMessage(token, chatId, "✅ <b>Test réussi.</b> Les nouvelles demandes de devis arriveront ici.", null);
        } catch (TelegramClient.TelegramException error) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "telegram_failed", error.getMessage());
        }
    }

    // ------------------------------------------------------------ the alerts

    /** A new demande is drafted: every linked phone gets it, with its PDF. */
    @EventListener
    public void onDrafted(QuoteDraftedEvent event) {
        Optional<String> token = token();
        if (token.isEmpty()) return;
        for (TelegramChat chat : chats.findAllByOrderByLinkedAtAsc()) {
            try {
                announce(token.get(), chat.getChatId(), event.quoteId(), true);
                tx.executeWithoutResult(s -> chats.findById(chat.getChatId()).ifPresent(c -> {
                    c.setLastQuoteId(event.quoteId());
                    chats.save(c);
                }));
            } catch (RuntimeException error) {
                log.warn("Telegram alert to {} failed: {}", chat.getChatId(), error.getMessage());
            }
        }
    }

    /** The summary, the e-mail and the PDF of a devis, with its buttons. */
    private void announce(String token, long chatId, UUID quoteId, boolean isNew) {
        Quote quote = fresh(quoteId).orElseThrow();
        QuoteAgentDtos.DevisResponse devis = agent.devis(quoteId);
        StringBuilder text = new StringBuilder();
        if (isNew) {
            text.append("🔔 <b>Nouvelle demande de devis</b> ").append(esc(quote.getReference())).append("\n\n");
            text.append("👤 ").append(esc(nz(quote.getContactName())));
            if (quote.getCompanyName() != null && !quote.getCompanyName().isBlank()) {
                text.append(" — ").append(esc(quote.getCompanyName()));
            }
            text.append("\n✉️ ").append(esc(quote.getContactEmail()));
            if (quote.getContactPhone() != null && !quote.getContactPhone().isBlank()) {
                text.append("\n📞 ").append(esc(quote.getContactPhone()));
            }
            if (quote.getDeliveryCity() != null && !quote.getDeliveryCity().isBlank()) {
                text.append("\n📍 ").append(esc(quote.getDeliveryCity()));
            }
            if (quote.getMessage() != null && !quote.getMessage().isBlank()) {
                text.append("\n💬 « ").append(esc(cut(quote.getMessage(), 400))).append(" »");
            }
            text.append("\n\n");
        } else {
            text.append("✏️ <b>Devis ").append(esc(quote.getReference())).append(" modifié</b>\n\n");
        }
        text.append(lines(devis));
        if (quote.getDraftBody() != null && !quote.getDraftBody().isBlank()) {
            text.append("\n\n<b>E-mail préparé</b>\n<blockquote expandable>")
                    .append("Objet : ").append(esc(nz(quote.getDraftSubject()))).append("\n\n")
                    .append(esc(cut(quote.getDraftBody(), 2400))).append("</blockquote>");
        }
        boolean sent = quote.getDraftStatus() == QuoteDraftStatus.SENT;
        JsonNode keyboard = sent ? null : keyboard(quoteId);
        Optional<QuoteDocument> pdf = pdf(quoteId);
        if (pdf.isPresent()) {
            client.sendMessage(token, chatId, text.toString(), null);
            client.sendDocument(token, chatId, pdf.get().getFileName(), pdf.get().getPdf(),
                    "📎 <b>" + esc(pdf.get().getFileName()) + "</b>\nÀ envoyer à " + esc(quote.getContactEmail()), keyboard);
        } else {
            client.sendMessage(token, chatId, text.toString(), keyboard);
        }
    }

    private String lines(QuoteAgentDtos.DevisResponse devis) {
        StringBuilder out = new StringBuilder("<b>Articles</b>\n");
        for (int i = 0; i < devis.lines().size(); i++) {
            QuoteAgentDtos.DevisLine line = devis.lines().get(i);
            out.append(i + 1).append(". ").append(esc(line.name())).append(" — ").append(line.quantity())
                    .append(line.packQuantity() == null ? "" : " lot" + (line.quantity() > 1 ? "s" : "") + " de " + line.packQuantity())
                    .append(" × ")
                    .append(line.unitPrice() == null ? "<i>à confirmer</i>" : money(line.unitPrice()))
                    .append('\n');
        }
        out.append("\nTotal HT : <b>").append(money(devis.totalHt())).append(" TND</b>")
                .append("\nTVA ").append(devis.vatRate().stripTrailingZeros().toPlainString()).append(" % : ")
                .append(money(devis.vat()))
                .append("\nTotal TTC : <b>").append(money(devis.totalTtc())).append(" TND</b>");
        if (devis.hasUnpricedLines()) out.append("\n⚠️ Certains prix sont à confirmer.");
        return out.toString();
    }

    private JsonNode keyboard(UUID quoteId) {
        ObjectNode markup = client.body();
        ArrayNode rows = markup.putArray("inline_keyboard");
        ArrayNode first = rows.addArray();
        first.addObject().put("text", "✅ Envoyer au client").put("callback_data", "send:" + quoteId);
        first.addObject().put("text", "✏️ Modifier").put("callback_data", "edit:" + quoteId);
        // Telegram accepts only public https links on a button.
        if (env.publicUrl().startsWith("https://")) {
            rows.addArray().addObject().put("text", "🌐 Ouvrir sur le site")
                    .put("url", env.publicUrl() + "/fr/admin/quotes?open=" + quoteId);
        }
        return markup;
    }

    // ------------------------------------------------------------ the updates

    /** An update from Telegram (webhook or polling); handled one at a time, off the request thread. */
    public void receive(JsonNode update) {
        if (env.async()) handlers.submit(() -> safely(update));
        else safely(update);
    }

    public boolean webhookSecretMatches(String secret) {
        return bots.findById(TelegramBotSettings.SINGLETON)
                .map(bot -> bot.getWebhookSecret().equals(secret)).orElse(false);
    }

    private void safely(JsonNode update) {
        try {
            handle(update);
        } catch (RuntimeException error) {
            log.warn("Telegram update failed: {}", error.getMessage());
        }
    }

    private void handle(JsonNode update) {
        Optional<String> token = token();
        if (token.isEmpty()) return;
        if (update.has("callback_query")) {
            JsonNode callback = update.path("callback_query");
            long chatId = callback.path("message").path("chat").path("id").asLong();
            client.answerCallback(token.get(), callback.path("id").asText(), null);
            if (chats.findById(chatId).isEmpty()) return;
            onButton(token.get(), chatId, callback.path("data").asText(""));
            return;
        }
        JsonNode message = update.path("message");
        if (message.isMissingNode()) return;
        long chatId = message.path("chat").path("id").asLong();
        String text = message.path("text").asText("").strip();
        if (text.startsWith("/start")) {
            onStart(token.get(), chatId, message, text.substring(6).strip());
            return;
        }
        Optional<TelegramChat> chat = chats.findById(chatId);
        if (chat.isEmpty()) {
            client.sendMessage(token.get(), chatId,
                    "🔒 Ce bot est privé. Reliez votre téléphone depuis le back office : Agent devis › Telegram.", null);
            return;
        }
        String command = text.split("\\s+")[0].toLowerCase().replaceAll("@.*$", "");
        switch (command) {
            case "/aide", "/help" -> client.sendMessage(token.get(), chatId, esc(HELP), null);
            case "/annuler", "/cancel" -> {
                setEditing(chatId, null);
                client.sendMessage(token.get(), chatId, "D'accord, modification arrêtée.", null);
            }
            case "/edit", "/modifier" -> startEdit(token.get(), chatId, chat.get(), text.substring(command.length()).strip());
            default -> {
                if (text.isBlank()) return;
                UUID editing = chat.get().getEditingQuoteId();
                if (editing == null) {
                    client.sendMessage(token.get(), chatId,
                            "Pour modifier un devis, touchez ✏️ Modifier sous son PDF, ou tapez /edit.\n/aide pour l'aide.", null);
                } else {
                    applyEdit(token.get(), chatId, editing, text);
                }
            }
        }
    }

    private void onStart(String token, long chatId, JsonNode message, String code) {
        if (chats.findById(chatId).isPresent()) {
            client.sendMessage(token, chatId, "✅ Ce téléphone est déjà relié. Les demandes de devis arrivent ici.\n\n"
                    + esc(HELP), null);
            return;
        }
        Instant expires = code.isBlank() ? null : linkCodes.remove(code.toUpperCase());
        if (expires == null || expires.isBefore(Instant.now())) {
            client.sendMessage(token, chatId, "🔒 Code absent ou expiré. Dans le back office (Agent devis › Telegram), "
                    + "cliquez « Relier un téléphone » pour en obtenir un nouveau.", null);
            return;
        }
        JsonNode from = message.path("from");
        String name = (from.path("first_name").asText("") + " " + from.path("last_name").asText("")).strip();
        if (name.isBlank()) name = from.path("username").asText("Administrateur");
        chats.save(new TelegramChat(chatId, cut(name, 120)));
        client.sendMessage(token, chatId, "✅ <b>Téléphone relié.</b> Vous recevrez ici chaque nouvelle demande de devis, "
                + "avec le PDF et l'e-mail préparé.\n\n" + esc(HELP), null);
    }

    private void onButton(String token, long chatId, String data) {
        int colon = data.indexOf(':');
        if (colon < 0) return;
        String action = data.substring(0, colon);
        UUID quoteId;
        try {
            quoteId = UUID.fromString(data.substring(colon + 1));
        } catch (IllegalArgumentException unreadable) {
            return;
        }
        Quote quote = fresh(quoteId).orElse(null);
        if (quote == null) {
            client.sendMessage(token, chatId, "Ce devis n'existe plus.", null);
            return;
        }
        if (quote.getDraftStatus() == QuoteDraftStatus.SENT && !"no".equals(action)) {
            client.sendMessage(token, chatId, "ℹ️ Le devis " + esc(quote.getReference()) + " a déjà été envoyé à "
                    + esc(nz(quote.getSentTo())) + ".", null);
            return;
        }
        switch (action) {
            case "send" -> {
                ObjectNode markup = client.body();
                ArrayNode row = markup.putArray("inline_keyboard").addArray();
                row.addObject().put("text", "✅ Oui, envoyer").put("callback_data", "ok:" + quoteId);
                row.addObject().put("text", "❌ Non").put("callback_data", "no:" + quoteId);
                String attachment = pdf(quoteId).map(d -> "\n📎 " + esc(d.getFileName())).orElse("");
                client.sendMessage(token, chatId, "Envoyer le devis <b>" + esc(quote.getReference()) + "</b> à <b>"
                        + esc(quote.getContactEmail()) + "</b> ?" + attachment, markup);
            }
            case "ok" -> send(token, chatId, quote);
            case "no" -> client.sendMessage(token, chatId, "Envoi annulé.", null);
            case "edit" -> startEdit(token, chatId, chats.findById(chatId).orElseThrow(), quote.getReference());
            default -> { }
        }
    }

    private void send(String token, long chatId, Quote quote) {
        try {
            agent.send(quote.getId(), new QuoteAgentDtos.DraftRequest(nz(quote.getDraftSubject()), nz(quote.getDraftBody())));
            setEditing(chatId, null);
            client.sendMessage(token, chatId, "✅ <b>Devis " + esc(quote.getReference()) + " envoyé</b> à "
                    + esc(quote.getContactEmail()) + ".", null);
        } catch (ApiException error) {
            client.sendMessage(token, chatId, "❌ Pas envoyé : " + esc(error.getMessage()), null);
        } catch (RuntimeException error) {
            client.sendMessage(token, chatId, "❌ Pas envoyé : " + esc(nz(error.getMessage())), null);
        }
    }

    private void startEdit(String token, long chatId, TelegramChat chat, String reference) {
        UUID quoteId = null;
        if (!reference.isBlank()) {
            quoteId = quotes.findByReference(reference.toUpperCase()).map(Quote::getId).orElse(null);
            if (quoteId == null) {
                client.sendMessage(token, chatId, "Je ne trouve pas le devis " + esc(reference) + ".", null);
                return;
            }
        } else {
            quoteId = chat.getEditingQuoteId() != null ? chat.getEditingQuoteId() : chat.getLastQuoteId();
        }
        if (quoteId == null) {
            client.sendMessage(token, chatId, "Aucun devis reçu ici pour l'instant. Tapez /edit DEV-2026-0007.", null);
            return;
        }
        Quote quote = fresh(quoteId).orElseThrow();
        if (quote.getDraftStatus() == QuoteDraftStatus.SENT) {
            client.sendMessage(token, chatId, "ℹ️ Le devis " + esc(quote.getReference()) + " a déjà été envoyé.", null);
            return;
        }
        if (!agent.aiConfigured()) {
            client.sendMessage(token, chatId, "L'IA n'est pas configurée sur le serveur : modifiez ce devis dans le back office.", null);
            return;
        }
        setEditing(chatId, quoteId);
        client.sendMessage(token, chatId, "✏️ <b>Modification du devis " + esc(quote.getReference()) + "</b>\n\n"
                + lines(agent.devis(quoteId)) + "\n\nÉcrivez ce qu'il faut changer, par exemple :\n"
                + "« ligne 2 à 15,500 », « moutarde : 3 lots », « TVA 7 », « validité 30 jours »,\n"
                + "« note : livraison offerte », « e-mail : plus court ».\n/annuler pour arrêter.", null);
    }

    private void applyEdit(String token, long chatId, UUID quoteId, String instruction) {
        Quote quote = fresh(quoteId).orElse(null);
        if (quote == null || quote.getDraftStatus() == QuoteDraftStatus.SENT) {
            setEditing(chatId, null);
            client.sendMessage(token, chatId, "Ce devis ne peut plus être modifié.", null);
            return;
        }
        QuoteAgentDtos.DevisResponse before = agent.devis(quoteId);
        TelegramEditor.Edit edit;
        try {
            edit = editor.interpret(before, instruction, agent.currentModel());
        } catch (RuntimeException error) {
            edit = new TelegramEditor.Edit(null, null, "Je n'ai pas compris : pouvez-vous reformuler ?");
        }
        if (edit.question() != null) {
            client.sendMessage(token, chatId, "🤔 " + esc(edit.question()), null);
            return;
        }
        try {
            QuoteAgentDtos.DevisResponse after = agent.generatePdf(quoteId, edit.request());
            List<String> changes = changes(before, after);
            if (edit.emailInstruction() != null) {
                Quote current = fresh(quoteId).orElseThrow();
                String revised = editor.reviseEmail(nz(current.getDraftBody()), edit.emailInstruction(), agent.currentModel());
                if (revised != null) {
                    agent.saveDraft(quoteId, new QuoteAgentDtos.DraftRequest(nz(current.getDraftSubject()), revised));
                    changes.add("E-mail : " + edit.emailInstruction());
                } else {
                    changes.add("E-mail : pas pu être réécrit, il reste comme avant.");
                }
            }
            client.sendMessage(token, chatId, changes.isEmpty() ? "Rien n'a changé." : "✅ <b>Changements</b>\n• "
                    + String.join("\n• ", changes.stream().map(TelegramService::esc).toList()), null);
            announce(token, chatId, quoteId, false);
            client.sendMessage(token, chatId, "Autre changement ? Écrivez-le. Sinon touchez ✅ Envoyer au client, ou /annuler.", null);
        } catch (ApiException error) {
            client.sendMessage(token, chatId, "❌ " + esc(error.getMessage()), null);
        }
    }

    /** What the edit changed, line by line, in words the administrator can check. */
    static List<String> changes(QuoteAgentDtos.DevisResponse before, QuoteAgentDtos.DevisResponse after) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(before.lines().size(), after.lines().size()); i++) {
            QuoteAgentDtos.DevisLine a = before.lines().get(i);
            QuoteAgentDtos.DevisLine b = after.lines().get(i);
            String label = "Ligne " + (i + 1) + " (" + b.name() + ")";
            if (!Objects.equals(a.name(), b.name())) out.add("Ligne " + (i + 1) + " : « " + a.name() + " » → « " + b.name() + " »");
            if (a.quantity() != b.quantity()) out.add(label + " : quantité " + a.quantity() + " → " + b.quantity());
            if (!samePrice(a.unitPrice(), b.unitPrice())) {
                out.add(label + " : prix " + price(a.unitPrice()) + " → " + price(b.unitPrice()));
            }
        }
        if (before.vatRate().compareTo(after.vatRate()) != 0) {
            out.add("TVA : " + before.vatRate().stripTrailingZeros().toPlainString() + " % → "
                    + after.vatRate().stripTrailingZeros().toPlainString() + " %");
        }
        if (before.validityDays() != after.validityDays()) {
            out.add("Validité : " + before.validityDays() + " → " + after.validityDays() + " jours");
        }
        if (!Objects.equals(before.notes(), after.notes())) {
            out.add("Note : " + (after.notes() == null ? "retirée" : "« " + after.notes() + " »"));
        }
        if (!out.isEmpty()) out.add("Total TTC : " + money(after.totalTtc()) + " TND");
        return out;
    }

    // ------------------------------------------------------------ listening

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        token().ifPresent(token -> bots.findById(TelegramBotSettings.SINGLETON)
                .ifPresent(bot -> listen(token, bot.getWebhookSecret())));
    }

    private void listen(String token, String secret) {
        if (webhookMode()) {
            stopPolling();
            try {
                client.setWebhook(token, webhookBaseUrl + "/api/telegram/webhook", secret);
            } catch (TelegramClient.TelegramException error) {
                log.warn("Telegram webhook could not be set: {}", error.getMessage());
            }
            return;
        }
        if (!pollingAllowed) return;
        try {
            client.deleteWebhook(token);
        } catch (TelegramClient.TelegramException error) {
            log.warn("Telegram webhook could not be removed: {}", error.getMessage());
        }
        startPolling();
    }

    private synchronized void startPolling() {
        if (poller != null && poller.isAlive()) return;
        stopping = false;
        poller = daemon("telegram-poller").newThread(this::poll);
        poller.start();
    }

    private synchronized void stopPolling() {
        stopping = true;
        if (poller != null) poller.interrupt();
        poller = null;
    }

    private void poll() {
        long offset = 0;
        while (!stopping && !Thread.currentThread().isInterrupted()) {
            Optional<String> token = token();
            if (token.isEmpty()) return;
            try {
                for (JsonNode update : client.getUpdates(token.get(), offset, 25)) {
                    offset = Math.max(offset, update.path("update_id").asLong() + 1);
                    safely(update);
                }
            } catch (RuntimeException error) {
                if (stopping) return;
                log.debug("Telegram polling paused: {}", error.getMessage());
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }

    @PreDestroy
    void stop() {
        stopPolling();
        handlers.shutdownNow();
    }

    // ------------------------------------------------------------ helpers

    private boolean webhookMode() {
        return webhookBaseUrl.startsWith("https://");
    }

    /**
     * The quote as stored now. Read in its own transaction: right after a
     * demande is submitted, the thread still holds the submitting request's
     * persistence context, whose copy has no draft yet.
     */
    private Optional<Quote> fresh(UUID quoteId) {
        return Optional.ofNullable(tx.execute(s -> quotes.findById(quoteId).orElse(null)));
    }

    private Optional<String> token() {
        return bots.findById(TelegramBotSettings.SINGLETON).map(bot -> cipher.decrypt(bot.getTokenCipher()));
    }

    private Optional<QuoteDocument> pdf(UUID quoteId) {
        try {
            return Optional.of(agent.pdf(quoteId));
        } catch (ApiException missing) {
            return Optional.empty();
        }
    }

    private void requireLinked(long chatId) {
        if (chats.findById(chatId).isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "telegram_chat_unknown", "Ce téléphone n'est pas relié.");
        }
    }

    private void setEditing(long chatId, UUID quoteId) {
        tx.executeWithoutResult(s -> chats.findById(chatId).ifPresent(chat -> {
            chat.setEditingQuoteId(quoteId);
            if (quoteId != null) chat.setLastQuoteId(quoteId);
            chats.save(chat);
        }));
    }

    private static boolean samePrice(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static String price(BigDecimal value) {
        return value == null ? "à confirmer" : money(value);
    }

    static String money(BigDecimal amount) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols();
        symbols.setDecimalSeparator(',');
        symbols.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0.000", symbols).format(amount.setScale(3, RoundingMode.HALF_UP));
    }

    static String esc(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static String cut(String value, int max) {
        return value.length() > max ? value.substring(0, max - 1) + "…" : value;
    }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }
}
