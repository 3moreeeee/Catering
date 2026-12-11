package tn.com.catering.identity.quoteagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tn.com.catering.identity.aiimport.PriceListRow;
import tn.com.catering.identity.aiimport.PriceListRowRepository;
import tn.com.catering.identity.entities.QuoteDraftStatus;
import tn.com.catering.identity.entities.QuoteStatus;
import tn.com.catering.identity.quoteagent.mail.Mailer;
import tn.com.catering.identity.repositories.CartRepository;
import tn.com.catering.identity.repositories.ProductRepository;
import tn.com.catering.identity.repositories.QuoteRepository;

/**
 * The quote agent end to end, with the language model and the mail transport
 * replaced by mocks: a guest's demande is priced from the price list, drafted,
 * announced to the team, then corrected and sent by an administrator.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:quote-agent-test;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.jwt.secret=test-only-secret-that-is-longer-than-thirty-two-characters",
        "app.admin.email=admin@fk.test",
        "app.admin.password=AdminPassword123!",
        "app.catalog.seed-on-startup=false",
        "app.catalog.reconcile-on-startup=false",
        "app.quote-agent.ai.api-key=test-key",
        "app.quote-agent.async=false"
})
@AutoConfigureMockMvc
class QuoteAgentIntegrationTest {

    private static final String PRICED = """
            {"sourceId":"qa-1","slug":"bac-gn11","nameFr":"Bac gastronorme inox GN 1/1","categoryId":"food",
             "price":89.500,"currency":"TND","images":[{"src":"/img/gn11.webp","altFr":"Bac"}]}
            """;
    private static final String UNPRICED = """
            {"sourceId":"qa-2","slug":"sirop-fraise-70","nameFr":"Sirop parfum fraise MONIN 70cl","categoryId":"monin",
             "images":[{"src":"/img/fraise.webp","altFr":"Sirop"}]}
            """;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired QuoteRepository quotes;
    @Autowired CartRepository carts;
    @Autowired ProductRepository products;
    @Autowired PriceListRowRepository priceRows;
    @Autowired QuoteAgentSettingsRepository settings;

    @MockitoBean QuoteWriterClient writer;
    @MockitoBean Mailer mailer;
    @Autowired tn.com.catering.identity.quoteagent.pricing.ProductPriceLinkRepository priceLinks;
    private String bac;
    private String sirop;
    @MockitoBean tn.com.catering.identity.quoteagent.telegram.TelegramClient telegram;
    @Autowired tn.com.catering.identity.quoteagent.telegram.TelegramBotSettingsRepository telegramBots;
    @Autowired tn.com.catering.identity.quoteagent.telegram.TelegramChatRepository telegramChats;

    private Cookie admin;

    @BeforeEach
    void reset() throws Exception {
        quotes.deleteAll();
        carts.deleteAll();
        products.deleteAll();
        priceRows.deleteAll();
        settings.deleteAll();
        priceLinks.deleteAll();
        telegramChats.deleteAll();
        telegramBots.deleteAll();
        org.mockito.Mockito.reset(writer, mailer, telegram);
        when(mailer.deliversForReal()).thenReturn(true);
        when(mailer.transport()).thenReturn("smtp");
        admin = login();
        // The PDF's price for the bac differs from the catalogue's 89,500: the PDF wins.
        priceRows.save(new PriceListRow("Inox 2026", "inox.pdf", 2, 0, "Gastronormes", "Bac gastronorme inox GN 1/1",
                new BigDecimal("92.000"), "92,000", null, null));
        priceRows.save(new PriceListRow("MONIN 2026", "monin.pdf", 1, 1, "Sirops", "Sirop Fraise MONIN 70 cl",
                new BigDecimal("21.500"), "21,500", "Carton de 6", 6));
        priceRows.save(new PriceListRow("MONIN 2026", "monin.pdf", 1, 2, "Sirops", "Sirop Fraise MONIN 25 cl",
                new BigDecimal("9.900"), "9,900", "Carton de 6", 6));
        bac = createProduct(PRICED);
        sirop = createProduct(UNPRICED);
    }

    @Test
    void aDemandeIsPricedFromThePriceListDraftedAndAnnouncedThenSentByAnAdministrator() throws Exception {
        mvc.perform(put("/api/admin/quote-agent/settings").cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"enabled":true,"notifyEmails":"owner@fk.test; sales@fk.test",
                                 "senderName":"FK Catering","replyTo":"sales@fk.test","signature":"L'équipe FK",
                                 "validityDays":10,"vatRate":19}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notifyEmails").value("owner@fk.test, sales@fk.test"));

        // The model picks the price-list row; it never writes the number itself.
        when(writer.completeJson(anyString(), contains("rapproches"), anyString())).thenReturn("{\"index\":0}");
        when(writer.completeJson(anyString(), contains("Tu rédiges"), anyString())).thenReturn("""
                {"subject":"Votre devis FK","intro":"Bonjour Salma,\\n\\nMerci pour votre demande.","closing":"Bien à vous,"}
                """);

        // Once, before any demande: the agent proposes a line of the price list for
        // each product, and the administrator checks them in "Prix des produits".
        mvc.perform(post("/api/admin/price-links/propose").cookie(admin)).andExpect(status().isOk());
        JsonNode overview = read(mvc.perform(get("/api/admin/price-links").cookie(admin))
                .andExpect(jsonPath("$.counts.total").value(2))
                .andExpect(jsonPath("$.counts.checked").value(0))
                .andExpect(jsonPath("$.counts.sureProposals").value(1)));
        JsonNode siropItem = null;
        for (JsonNode item : overview.get("items")) if (item.get("productId").asText().equals(sirop)) siropItem = item;
        assertThat(siropItem.get("proposalSource").asText()).isEqualTo("AI");
        assertThat(siropItem.get("proposal").get("name").asText()).isEqualTo("Sirop Fraise MONIN 70 cl");
        assertThat(siropItem.get("price").asText()).contains("21,500");
        mvc.perform(post("/api/admin/price-links/confirm-sure").cookie(admin)).andExpect(jsonPath("$.confirmed").value(1));
        mvc.perform(put("/api/admin/price-links/" + sirop).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("action", "CONFIRM_ROW",
                                "rowKey", siropItem.get("proposal").get("key").asText()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CONFIRMED"));
        mvc.perform(get("/api/admin/price-links").cookie(admin)).andExpect(jsonPath("$.counts.checked").value(2));

        String quoteId = submitGuest();

        JsonNode draft = read(mvc.perform(get("/api/admin/quotes/" + quoteId + "/draft").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.subject").value("Votre devis FK")));
        String body = draft.get("body").asText();
        assertThat(body).startsWith("Bonjour Salma,").contains("L'équipe FK").doesNotContain("Total HT");
        // The figures are in the devis PDF, drawn at once with the default terms:
        // 2 x 92,000 + 3 x 21,500, both from the price list (not the catalogue's 89,500) = 248,500 HT.
        mvc.perform(get("/api/admin/quotes/" + quoteId + "/devis").cookie(admin))
                .andExpect(jsonPath("$.totalHt").value(248.5))
                .andExpect(jsonPath("$.vat").value(47.215))
                .andExpect(jsonPath("$.totalTtc").value(295.715))
                .andExpect(jsonPath("$.validityDays").value(10))
                .andExpect(jsonPath("$.pdfFile").value(org.hamcrest.Matchers.startsWith("Devis-DEV-")));

        mvc.perform(get("/api/quotes/" + quoteId).cookie(admin))
                .andExpect(jsonPath("$.hasUnpricedLines").value(false))
                .andExpect(jsonPath("$.draftStatus").value("READY"))
                .andExpect(jsonPath("$.lines[1].priceSource").value(org.hamcrest.Matchers.containsString("Sirop Fraise MONIN 70 cl")))
                .andExpect(jsonPath("$.lines[0].priceSource").value(
                        "PDF « Inox 2026 », page 2 : Bac gastronorme inox GN 1/1 — 92,000 TND HT ✓"));

        // The team was told, the client not yet.
        ArgumentCaptor<Mailer.OutgoingMail> mails = ArgumentCaptor.forClass(Mailer.OutgoingMail.class);
        verify(mailer, times(1)).send(mails.capture());
        assertThat(mails.getValue().to()).containsExactly("owner@fk.test", "sales@fk.test");
        assertThat(mails.getValue().text()).contains("/fr/admin/quotes?open=" + quoteId);

        // The administrator corrects the e-mail and sends it.
        mvc.perform(post("/api/admin/quotes/" + quoteId + "/draft/send").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("subject", "Votre devis corrigé",
                                "body", body.replace("Merci pour votre demande.", "Merci beaucoup.")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.sentTo").value("salma@clinique.tn"));

        verify(mailer, times(2)).send(mails.capture());
        Mailer.OutgoingMail toClient = mails.getValue();
        assertThat(toClient.to()).containsExactly("salma@clinique.tn");
        assertThat(toClient.subject()).isEqualTo("Votre devis corrigé");
        assertThat(toClient.text()).contains("Merci beaucoup.");
        assertThat(toClient.replyTo()).isEqualTo("sales@fk.test");
        assertThat(toClient.attachments()).singleElement()
                .satisfies(file -> assertThat(file.fileName()).endsWith(".pdf"));
        assertThat(quotes.findById(UUID.fromString(quoteId)).orElseThrow().getStatus()).isEqualTo(QuoteStatus.ANSWERED);

        // A sent devis cannot be rewritten or sent twice.
        mvc.perform(post("/api/admin/quotes/" + quoteId + "/draft/regenerate").cookie(admin))
                .andExpect(status().isConflict());
    }

    @Test
    void withoutAWorkingModelTheDraftFallsBackToTheTemplateAndLeavesUnknownPricesOpen() throws Exception {
        when(writer.completeJson(anyString(), anyString(), anyString()))
                .thenThrow(new QuoteWriterClient.WriterException("Le modèle a répondu 429.", null));
        mvc.perform(post("/api/admin/price-links/propose").cookie(admin)).andExpect(status().isOk());
        mvc.perform(post("/api/admin/price-links/confirm-sure").cookie(admin)).andExpect(jsonPath("$.confirmed").value(1));

        String quoteId = submitGuest();

        mvc.perform(get("/api/admin/quotes/" + quoteId + "/draft").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("429")))
                .andExpect(jsonPath("$.body").value(org.hamcrest.Matchers.containsString("ci-joint")));
        // The bac was paired without the model; the sirop, never checked, stays open and says why.
        mvc.perform(get("/api/quotes/" + quoteId).cookie(admin))
                .andExpect(jsonPath("$.lines[1].priceSource").value(org.hamcrest.Matchers.containsString("pas encore vérifié")));
        mvc.perform(get("/api/admin/quotes/" + quoteId + "/devis").cookie(admin))
                .andExpect(jsonPath("$.lines[0].unitPrice").value(92.0))
                .andExpect(jsonPath("$.lines[1].unitPrice").doesNotExist())
                .andExpect(jsonPath("$.hasUnpricedLines").value(true));
        // No notification address is set by default, so nobody was mailed.
        verify(mailer, never()).send(any());
    }

    @Test
    void nothingIsSentWhenNoMailTransportIsConfiguredAndOnlyAdministratorsReachTheAgent() throws Exception {
        when(mailer.deliversForReal()).thenReturn(false);
        when(writer.completeJson(anyString(), anyString(), anyString())).thenReturn("{}");
        String quoteId = submitGuest();

        mvc.perform(post("/api/admin/quotes/" + quoteId + "/draft/send").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"subject\":\"S\",\"body\":\"B\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("mail_not_configured"));
        assertThat(quotes.findById(UUID.fromString(quoteId)).orElseThrow().getDraftStatus())
                .isEqualTo(QuoteDraftStatus.READY);

        mvc.perform(get("/api/admin/quote-agent/settings")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/quotes/" + quoteId + "/draft")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/quote-agent/status").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiConfigured").value(true))
                .andExpect(jsonPath("$.priceListRows").value(3));
    }

    @Test
    void theAdministratorCorrectsTheDevisGeneratesItsPdfAndSendsItAttached() throws Exception {
        String quoteId = submitGuest();
        JsonNode devis = read(mvc.perform(get("/api/admin/quotes/" + quoteId + "/devis").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pdfFile").value(org.hamcrest.Matchers.startsWith("Devis-DEV-")))
                .andExpect(jsonPath("$.hasUnpricedLines").value(true)));
        String bac = devis.get("lines").get(0).get("id").asText();
        String sirop = devis.get("lines").get(1).get("id").asText();

        // A new wording and quantity for the bac, a price typed for the sirop the PDF did not have.
        mvc.perform(post("/api/admin/quotes/" + quoteId + "/devis/pdf").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"lines":[{"id":"%s","name":"Bac GN 1/1 inox","quantity":4,"unitPrice":92},
                                          {"id":"%s","name":"Sirop de fraise MONIN 70cl","quantity":3,"unitPrice":20.000}],
                                 "vatRate":19,"validityDays":30,"notes":"Livraison offerte à Tunis."}
                                """.formatted(bac, sirop)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].name").value("Bac GN 1/1 inox"))
                .andExpect(jsonPath("$.lines[1].priceSource").value("Prix saisi par l'administrateur"))
                .andExpect(jsonPath("$.totalHt").value(428.0))
                .andExpect(jsonPath("$.vat").value(81.32))
                .andExpect(jsonPath("$.totalTtc").value(509.32))
                .andExpect(jsonPath("$.hasUnpricedLines").value(false))
                .andExpect(jsonPath("$.validityDays").value(30))
                .andExpect(jsonPath("$.pdfFile").value(org.hamcrest.Matchers.startsWith("Devis-DEV-")));

        byte[] pdf = mvc.perform(get("/api/admin/quotes/" + quoteId + "/devis/pdf").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        try (var doc = org.apache.pdfbox.pdmodel.PDDocument.load(pdf)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertThat(text).contains("DEVIS", "Bac GN 1/1 inox", "Clinique du Lac", "428,000", "509,320 TND",
                    "Offre valable 30 jours", "Livraison offerte à Tunis.");
        }

        // The e-mail now presents the PDF, and leaves with it.
        JsonNode draft = read(mvc.perform(get("/api/admin/quotes/" + quoteId + "/draft").cookie(admin))
                .andExpect(jsonPath("$.pdfFile").value(org.hamcrest.Matchers.startsWith("Devis-DEV-"))));
        assertThat(draft.get("body").asText()).contains("ci-joint").doesNotContain("Total HT");
        mvc.perform(post("/api/admin/quotes/" + quoteId + "/draft/send").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("subject", draft.get("subject").asText(),
                                "body", draft.get("body").asText()))))
                .andExpect(status().isOk());
        ArgumentCaptor<Mailer.OutgoingMail> mails = ArgumentCaptor.forClass(Mailer.OutgoingMail.class);
        verify(mailer).send(mails.capture());
        assertThat(mails.getValue().attachments()).singleElement().satisfies(file -> {
            assertThat(file.fileName()).startsWith("Devis-DEV-").endsWith(".pdf");
            assertThat(file.contentType()).isEqualTo("application/pdf");
            assertThat(file.content()).isEqualTo(pdf);
        });

        // A sent devis cannot be changed any more.
        mvc.perform(post("/api/admin/quotes/" + quoteId + "/devis/pdf").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"lines":[{"id":"%s","name":"Bac","quantity":1,"unitPrice":1}],"vatRate":19,"validityDays":30}
                                """.formatted(bac)))
                .andExpect(status().isConflict());
    }

    @Test
    void anAdministratorLinksTelegramGetsTheDevisChangesItInWordsAndSendsIt() throws Exception {
        when(telegram.body()).thenAnswer(call -> json.createObjectNode());
        when(telegram.getMe(anyString())).thenReturn("fk_devis_bot");
        String token = "123456789:AAH-abcdefghijklmnopqrstuvwxyz0123456";

        mvc.perform(put("/api/admin/quote-agent/telegram").cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"not-a-token\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/quote-agent/telegram").cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.botUsername").value("fk_devis_bot"))
                .andExpect(jsonPath("$.mode").value("polling"));
        assertThat(telegramBots.findAll().get(0).getTokenCipher()).doesNotContain("AAH");

        // The phone is linked with a one-time code; a wrong secret or code links nothing.
        String code = read(mvc.perform(post("/api/admin/quote-agent/telegram/link-code").cookie(admin))
                .andExpect(jsonPath("$.url").value(org.hamcrest.Matchers.startsWith("https://t.me/fk_devis_bot?start="))))
                .get("code").asText();
        update("wrong-secret", "{\"update_id\":1,\"message\":{\"chat\":{\"id\":4242},\"from\":{\"first_name\":\"Omar\"},\"text\":\"/start " + code + "\"}}");
        update(null, "{\"update_id\":2,\"message\":{\"chat\":{\"id\":4242},\"from\":{\"first_name\":\"Omar\"},\"text\":\"/start NOPE\"}}");
        mvc.perform(get("/api/admin/quote-agent/telegram").cookie(admin)).andExpect(jsonPath("$.chats.length()").value(0));
        update(null, "{\"update_id\":3,\"message\":{\"chat\":{\"id\":4242},\"from\":{\"first_name\":\"Omar\"},\"text\":\"/start " + code + "\"}}");
        mvc.perform(get("/api/admin/quote-agent/telegram").cookie(admin))
                .andExpect(jsonPath("$.chats[0].chatId").value(4242))
                .andExpect(jsonPath("$.chats[0].name").value("Omar"));

        // A demande arrives: the summary, then the PDF with its buttons.
        String quoteId = submitGuest();
        ArgumentCaptor<String> texts = ArgumentCaptor.forClass(String.class);
        verify(telegram, org.mockito.Mockito.atLeastOnce()).sendMessage(eq(token), eq(4242L), texts.capture(), any());
        assertThat(texts.getAllValues()).anySatisfy(text -> assertThat(text)
                .contains("Nouvelle demande de devis", "Clinique du Lac", "Bac gastronorme", "E-mail préparé"));
        ArgumentCaptor<com.fasterxml.jackson.databind.JsonNode> keyboard =
                ArgumentCaptor.forClass(com.fasterxml.jackson.databind.JsonNode.class);
        verify(telegram).sendDocument(eq(token), eq(4242L), org.mockito.ArgumentMatchers.startsWith("Devis-DEV-"),
                any(), anyString(), keyboard.capture());
        assertThat(keyboard.getValue().toString()).contains("send:" + quoteId, "edit:" + quoteId);

        // "Modifier", then plain words: the sirop the price list did not have gets a price.
        when(writer.completeJson(anyString(), contains("corriger un devis"), anyString()))
                .thenReturn("{\"understood\":true,\"lines\":[{\"line\":2,\"unitPrice\":20}],\"validityDays\":30}");
        tap("edit:" + quoteId);
        update(null, "{\"update_id\":10,\"message\":{\"chat\":{\"id\":4242},\"text\":\"mets le sirop à 20 et validité 30 jours\"}}");
        verify(telegram, org.mockito.Mockito.atLeastOnce()).sendMessage(eq(token), eq(4242L), texts.capture(), any());
        assertThat(texts.getAllValues()).anySatisfy(text -> assertThat(text)
                .contains("prix à confirmer → 20,000", "Validité : 15 → 30 jours"));
        mvc.perform(get("/api/admin/quotes/" + quoteId + "/devis").cookie(admin))
                .andExpect(jsonPath("$.lines[1].unitPrice").value(20.0))
                .andExpect(jsonPath("$.validityDays").value(30));
        verify(telegram, times(2)).sendDocument(eq(token), eq(4242L), anyString(), any(), anyString(), any());

        // "Envoyer", confirmed: the e-mail leaves with the PDF.
        tap("send:" + quoteId);
        verify(mailer, never()).send(any());
        tap("ok:" + quoteId);
        ArgumentCaptor<Mailer.OutgoingMail> mails = ArgumentCaptor.forClass(Mailer.OutgoingMail.class);
        verify(mailer).send(mails.capture());
        assertThat(mails.getValue().to()).containsExactly("salma@clinique.tn");
        assertThat(mails.getValue().attachments()).hasSize(1);
        verify(telegram, org.mockito.Mockito.atLeastOnce()).sendMessage(eq(token), eq(4242L), texts.capture(), any());
        assertThat(texts.getValue()).contains("envoyé", "salma@clinique.tn");

        // A stranger gets nothing.
        update(null, "{\"update_id\":20,\"callback_query\":{\"id\":\"x\",\"data\":\"ok:" + quoteId
                + "\",\"message\":{\"chat\":{\"id\":999}}}}");
        verify(mailer, times(1)).send(any());
    }

    private void tap(String data) throws Exception {
        update(null, "{\"update_id\":" + (int) (Math.random() * 100000) + ",\"callback_query\":{\"id\":\"cb\",\"data\":\""
                + data + "\",\"message\":{\"chat\":{\"id\":4242}}}}");
    }

    /** An update as Telegram's webhook delivers it; null means the right secret. */
    private void update(String secret, String body) throws Exception {
        String header = secret != null ? secret : telegramBots.findAll().get(0).getWebhookSecret();
        mvc.perform(post("/api/telegram/webhook").header("X-Telegram-Bot-Api-Secret-Token", header)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    @Test
    void aPriceSetByHandOrOnRequestIsUsedAndALineLeavingThePdfIsCheckedAgain() throws Exception {
        mvc.perform(post("/api/admin/price-links/propose").cookie(admin)).andExpect(status().isOk());
        mvc.perform(post("/api/admin/price-links/confirm-sure").cookie(admin)).andExpect(jsonPath("$.confirmed").value(1));
        mvc.perform(put("/api/admin/price-links/" + sirop).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"MANUAL\",\"price\":19.9}"))
                .andExpect(jsonPath("$.state").value("MANUAL"))
                .andExpect(jsonPath("$.price").value("19,900 TND HT l'unité"));
        String first = submitGuest();
        mvc.perform(get("/api/admin/quotes/" + first + "/devis").cookie(admin))
                .andExpect(jsonPath("$.lines[0].unitPrice").value(92.0))
                .andExpect(jsonPath("$.lines[1].unitPrice").value(19.9))
                .andExpect(jsonPath("$.lines[1].priceSource").value("Prix fixé par l'administrateur ✓"));

        // On request; and the bac's price list is removed: its pairing is checked again.
        mvc.perform(put("/api/admin/price-links/" + sirop).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"ON_REQUEST\"}"))
                .andExpect(jsonPath("$.state").value("ON_REQUEST"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/admin/imports/price-lists").param("listName", "Inox 2026").cookie(admin))
                .andExpect(status().isNoContent());
        JsonNode overview = read(mvc.perform(get("/api/admin/price-links").cookie(admin))
                .andExpect(jsonPath("$.counts.pending").value(1)));
        assertThat(overview.get("items").get(0).get("productId").asText()).isEqualTo(bac);
        assertThat(overview.get("items").get(0).get("note").asText()).contains("plus dans la liste");

        String second = submitGuest();
        mvc.perform(get("/api/admin/quotes/" + second + "/devis").cookie(admin))
                .andExpect(jsonPath("$.lines[0].unitPrice").doesNotExist())
                .andExpect(jsonPath("$.lines[1].unitPrice").doesNotExist())
                .andExpect(jsonPath("$.lines[1].priceSource").value("Prix sur demande"));
    }

    @Test
    void checkedPricesAreExportedAndImportedIntoAnotherDatabase() throws Exception {
        mvc.perform(post("/api/admin/price-links/propose").cookie(admin)).andExpect(status().isOk());
        mvc.perform(post("/api/admin/price-links/confirm-sure").cookie(admin)).andExpect(jsonPath("$.confirmed").value(1));
        mvc.perform(put("/api/admin/price-links/" + sirop).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"MANUAL\",\"price\":19.9}"))
                .andExpect(status().isOk());
        String exported = mvc.perform(get("/api/admin/price-links/export").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andReturn().getResponse().getContentAsString();

        // Another database: nothing checked yet, the same products and PDF.
        priceLinks.deleteAll();
        mvc.perform(get("/api/admin/price-links").cookie(admin)).andExpect(jsonPath("$.counts.checked").value(0));
        String unknownProduct = exported.replaceFirst("\\]$",
                ",{\"sourceId\":\"nope\",\"slug\":null,\"name\":\"Inconnu\",\"state\":\"ON_REQUEST\",\"rowKeys\":[],\"basis\":null,\"manualPrice\":null}]");
        mvc.perform(post("/api/admin/price-links/import").cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(unknownProduct))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(2))
                .andExpect(jsonPath("$.unknownProducts[0]").value("Inconnu"))
                .andExpect(jsonPath("$.missingLines.length()").value(0));
        mvc.perform(get("/api/admin/price-links").cookie(admin)).andExpect(jsonPath("$.counts.checked").value(2));
    }

    @Test
    void aTestEmailReportsTheTransportsError() throws Exception {
        doThrow(new Mailer.MailException("Envoi SMTP impossible : 535 Authentication failed", null))
                .when(mailer).send(any());
        mvc.perform(post("/api/admin/quote-agent/test-email").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"to\":\"owner@fk.test\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("535")));
    }

    @Test
    void theTeamEmailCarriesThePricesThePdfAndALinkThatSendsTheDevisOnce() throws Exception {
        mvc.perform(put("/api/admin/quote-agent/settings").cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"enabled":true,"notifyEmails":"owner@fk.test","senderName":"FK Catering",
                                 "validityDays":10,"vatRate":19}
                                """))
                .andExpect(status().isOk());
        when(writer.completeJson(anyString(), contains("rapproches"), anyString())).thenReturn("{\"index\":0}");
        when(writer.completeJson(anyString(), contains("Tu rédiges"), anyString())).thenReturn("""
                {"subject":"Votre devis FK","intro":"Bonjour Salma,\\n\\nMerci pour votre demande.","closing":"Bien à vous,"}
                """);
        mvc.perform(post("/api/admin/price-links/propose").cookie(admin)).andExpect(status().isOk());
        mvc.perform(post("/api/admin/price-links/confirm-sure").cookie(admin)).andExpect(status().isOk());
        JsonNode overview = read(mvc.perform(get("/api/admin/price-links").cookie(admin)));
        for (JsonNode item : overview.get("items")) {
            if (!item.get("state").asText().equals("CONFIRMED")) {
                mvc.perform(put("/api/admin/price-links/" + item.get("productId").asText()).cookie(admin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(java.util.Map.of("action", "CONFIRM_ROW",
                                        "rowKey", item.get("proposal").get("key").asText()))))
                        .andExpect(status().isOk());
            }
        }

        String quoteId = submitGuest();

        // The team's e-mail: the lines with their prices, the totals, the PDF and the two buttons.
        ArgumentCaptor<Mailer.OutgoingMail> mails = ArgumentCaptor.forClass(Mailer.OutgoingMail.class);
        verify(mailer, times(1)).send(mails.capture());
        Mailer.OutgoingMail team = mails.getValue();
        assertThat(team.to()).containsExactly("owner@fk.test");
        assertThat(team.subject()).endsWith("à valider");
        assertThat(team.html()).contains("Bac gastronorme inox GN 1/1", "184,000 TND", "248,500 TND", "295,715 TND",
                "Envoyer le devis au client", "/fr/admin/quotes?open=" + quoteId, "Votre devis FK");
        assertThat(team.attachments()).singleElement().satisfies(file -> assertThat(file.fileName()).endsWith(".pdf"));
        java.util.regex.Matcher link = java.util.regex.Pattern.compile("/fr/devis/([A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+)")
                .matcher(team.text());
        assertThat(link.find()).isTrue();
        String token = link.group(1);

        // Opening the link needs no account and changes nothing.
        mvc.perform(get("/api/quotes/actions/" + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reference").exists())
                .andExpect(jsonPath("$.contactEmail").value("salma@clinique.tn"))
                .andExpect(jsonPath("$.devis.totalHt").value(248.5))
                .andExpect(jsonPath("$.canSend").value(true));
        mvc.perform(get("/api/quotes/actions/" + token + "/pdf")).andExpect(status().isOk());
        verify(mailer, times(1)).send(any());

        // A link changed by one character, or one for another demande, opens nothing.
        String altered = token.substring(0, token.length() - 1) + (token.endsWith("A") ? "B" : "A");
        mvc.perform(get("/api/quotes/actions/" + altered)).andExpect(status().isNotFound());
        mvc.perform(post("/api/quotes/actions/" + altered + "/send")).andExpect(status().isNotFound());

        // The click sends the devis to the client, with the PDF, once.
        mvc.perform(post("/api/quotes/actions/" + token + "/send"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.draftStatus").value("SENT"))
                .andExpect(jsonPath("$.sentTo").value("salma@clinique.tn"))
                .andExpect(jsonPath("$.canSend").value(false));
        verify(mailer, times(2)).send(mails.capture());
        assertThat(mails.getValue().to()).containsExactly("salma@clinique.tn");
        assertThat(mails.getValue().subject()).isEqualTo("Votre devis FK");
        assertThat(mails.getValue().attachments()).singleElement()
                .satisfies(file -> assertThat(file.fileName()).endsWith(".pdf"));
        mvc.perform(post("/api/quotes/actions/" + token + "/send")).andExpect(status().isConflict());
        verify(mailer, times(2)).send(any());
    }

    @Test
    void aDiscountForAFaithfulClientComesOffTheTotalNotThePrices() throws Exception {
        when(writer.completeJson(anyString(), contains("rapproches"), anyString())).thenReturn("{\"index\":0}");
        when(writer.completeJson(anyString(), contains("Tu rédiges"), anyString())).thenReturn("""
                {"subject":"Votre devis FK","intro":"Bonjour Salma,","closing":"Bien à vous,"}
                """);
        mvc.perform(post("/api/admin/price-links/propose").cookie(admin)).andExpect(status().isOk());
        mvc.perform(post("/api/admin/price-links/confirm-sure").cookie(admin)).andExpect(status().isOk());
        JsonNode overview = read(mvc.perform(get("/api/admin/price-links").cookie(admin)));
        for (JsonNode item : overview.get("items")) {
            if (!item.get("state").asText().equals("CONFIRMED")) {
                mvc.perform(put("/api/admin/price-links/" + item.get("productId").asText()).cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("action", "CONFIRM_ROW",
                                "rowKey", item.get("proposal").get("key").asText()))));
            }
        }
        String quoteId = submitGuest();
        JsonNode devis = read(mvc.perform(get("/api/admin/quotes/" + quoteId + "/devis").cookie(admin)));
        java.util.List<java.util.Map<String, Object>> lines = new java.util.ArrayList<>();
        for (JsonNode line : devis.get("lines")) {
            lines.add(java.util.Map.of("id", line.get("id").asText(), "name", line.get("name").asText(),
                    "quantity", line.get("quantity").asInt(), "unitPrice", line.get("unitPrice").decimalValue()));
        }

        // 5 % on 248,500 HT: 12,425 off, 236,075 net, VAT on the net.
        mvc.perform(post("/api/admin/quotes/" + quoteId + "/devis/pdf").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("lines", lines, "vatRate", 19,
                                "validityDays", 10, "discountRate", 5))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grossHt").value(248.5))
                .andExpect(jsonPath("$.discountRate").value(5))
                .andExpect(jsonPath("$.discount").value(12.425))
                .andExpect(jsonPath("$.totalHt").value(236.075))
                .andExpect(jsonPath("$.vat").value(44.854))
                .andExpect(jsonPath("$.totalTtc").value(280.929))
                .andExpect(jsonPath("$.lines[0].unitPrice").value(92.0));

        // Saved again without naming it (an older screen), the discount stays.
        mvc.perform(post("/api/admin/quotes/" + quoteId + "/devis/pdf").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("lines", lines, "vatRate", 19,
                                "validityDays", 10))))
                .andExpect(jsonPath("$.discountRate").value(5))
                .andExpect(jsonPath("$.totalTtc").value(280.929));
        // And back to none.
        mvc.perform(post("/api/admin/quotes/" + quoteId + "/devis/pdf").cookie(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("lines", lines, "vatRate", 19,
                                "validityDays", 10, "discountRate", 0))))
                .andExpect(jsonPath("$.discount").value(0))
                .andExpect(jsonPath("$.totalHt").value(248.5));
        mvc.perform(get("/api/quotes/" + quoteId).cookie(admin))
                .andExpect(jsonPath("$.taxId").value("1234567/A/M/000"));
    }

    @Test
    void anExpiredLinkOpensNothing() throws Exception {
        QuoteActionTokens tokens = new QuoteActionTokens("", "test-only-secret-that-is-longer-than-thirty-two-characters");
        UUID id = UUID.randomUUID();
        String fresh = tokens.issue(id, java.time.Instant.now().plusSeconds(60));
        assertThat(tokens.verify(fresh, java.time.Instant.now())).contains(id);
        String old = tokens.issue(id, java.time.Instant.now().minusSeconds(1));
        assertThat(tokens.verify(old, java.time.Instant.now())).isEmpty();
        assertThat(new QuoteActionTokens("", "another-secret-that-is-longer-than-thirty-two-chars")
                .verify(fresh, java.time.Instant.now())).isEmpty();
        mvc.perform(get("/api/quotes/actions/" + old)).andExpect(status().isNotFound());
    }

    private String submitGuest() throws Exception {
        String priced = bac;
        String unpriced = sirop;
        return read(mvc.perform(post("/api/quotes/guest").header("X-Forwarded-For", "203.0.113." + (int) (Math.random() * 200))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"contactName":"Salma","companyName":"Clinique du Lac","taxId":"1234567/A/M/000","contactEmail":"Salma@Clinique.TN",
                                 "contactPhone":"+216 71 000 000","message":"Livraison à Tunis",
                                 "items":[{"productId":"%s","quantity":2},{"productId":"%s","quantity":3}]}
                                """.formatted(priced, unpriced)))
                .andExpect(status().isCreated())).get("id").asText();
    }

    private String createProduct(String body) throws Exception {
        return read(mvc.perform(post("/api/products").cookie(admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())).get("id").asText();
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin@fk.test\",\"password\":\"AdminPassword123!\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("FK_SESSION");
    }

    private JsonNode read(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
