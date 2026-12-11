package tn.com.catering.identity.quoteagent;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tn.com.catering.identity.entities.Quote;
import tn.com.catering.identity.entities.QuoteDraftStatus;

public final class QuoteAgentDtos {

    private QuoteAgentDtos() {}

    public record SettingsRequest(
            boolean enabled,
            @Size(max = 1000) String notifyEmails,
            @Size(max = 120) String senderName,
            @Email @Size(max = 254) String replyTo,
            @Size(max = 2000) String signature,
            @Size(max = 2000) String instructions,
            @Min(1) @Max(365) int validityDays,
            @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal vatRate,
            @Size(max = 120) String model) {}

    public record SettingsResponse(
            boolean enabled,
            String notifyEmails,
            String senderName,
            String replyTo,
            String signature,
            String instructions,
            int validityDays,
            BigDecimal vatRate,
            String model,
            Instant updatedAt) {

        static SettingsResponse of(QuoteAgentSettings s) {
            return new SettingsResponse(s.isEnabled(), s.getNotifyEmails(), s.getSenderName(), s.getReplyTo(),
                    s.getSignature(), s.getInstructions(), s.getValidityDays(), s.getVatRate(), s.getModel(),
                    s.getUpdatedAt());
        }
    }

    /** What is wired on the server; secrets are reported as present or not, never shown. */
    public record StatusResponse(
            boolean aiConfigured,
            String model,
            String mailTransport,
            boolean mailDelivers,
            String mailFrom,
            long priceListRows) {}

    public record TestEmailRequest(@NotBlank @Email String to) {}

    public record DraftRequest(
            @NotBlank @Size(max = 300) String subject,
            @NotBlank @Size(max = 20000) String body) {}

    public record DraftResponse(
            UUID quoteId,
            String reference,
            QuoteDraftStatus status,
            String subject,
            String body,
            String error,
            Instant generatedAt,
            Instant sentAt,
            String sentTo,
            String pdfFile,
            Instant pdfGeneratedAt) {

        static DraftResponse of(Quote q, QuoteDocument document) {
            return new DraftResponse(q.getId(), q.getReference(), q.getDraftStatus(), q.getDraftSubject(),
                    q.getDraftBody(), q.getDraftError(), q.getDraftGeneratedAt(), q.getSentAt(), q.getSentTo(),
                    document == null ? null : document.getFileName(),
                    document == null ? null : document.getGeneratedAt());
        }
    }

    /** One line as the administrator corrects it; a null price leaves it "à confirmer". */
    public record DevisLineRequest(
            @NotNull UUID id,
            @NotBlank @Size(max = 255) String name,
            @Min(1) @Max(1_000_000) int quantity,
            @DecimalMin("0") @Digits(integer = 9, fraction = 3) BigDecimal unitPrice) {}

    public record DevisRequest(
            @NotEmpty @Valid List<DevisLineRequest> lines,
            @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal vatRate,
            @Min(1) @Max(365) int validityDays,
            @Size(max = 2000) String notes,
            /** False keeps the e-mail as it is (the PDF is only brought up to date); missing means true. */
            Boolean rewriteEmail,
            /** A discount on the whole devis, in %, for a faithful client; missing keeps the current one. */
            @DecimalMin("0") @DecimalMax("90") @Digits(integer = 2, fraction = 2) BigDecimal discountRate) {

        public DevisRequest(List<DevisLineRequest> lines, BigDecimal vatRate, int validityDays, String notes) {
            this(lines, vatRate, validityDays, notes, null, null);
        }
    }

    public record DevisLine(
            UUID id,
            String name,
            String formatValue,
            int quantity,
            Integer packQuantity,
            String unitLabel,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            String priceSource) {}

    /**
     * One demande as the link in the team's e-mail shows it: the client, the
     * priced lines, the e-mail ready for the client, and whether it can be
     * sent from there ({@code blockedReason} says why not).
     */
    public record ActionView(
            UUID quoteId,
            String reference,
            Instant createdAt,
            String companyName,
            String taxId,
            String contactName,
            String contactEmail,
            String contactPhone,
            String deliveryCity,
            String message,
            DevisResponse devis,
            QuoteDraftStatus draftStatus,
            String subject,
            String body,
            Instant sentAt,
            String sentTo,
            boolean canSend,
            String blockedReason,
            String adminUrl) {}

    public record DevisResponse(
            UUID quoteId,
            String reference,
            List<DevisLine> lines,
            BigDecimal vatRate,
            int validityDays,
            String notes,
            BigDecimal totalHt,
            BigDecimal vat,
            BigDecimal totalTtc,
            boolean hasUnpricedLines,
            String pdfFile,
            Instant pdfGeneratedAt,
            boolean sent,
            /** Before the discount; totalHt is what remains after it. */
            BigDecimal grossHt,
            BigDecimal discountRate,
            BigDecimal discount) {}
}
