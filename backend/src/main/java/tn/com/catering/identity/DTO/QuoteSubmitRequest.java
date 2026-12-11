package tn.com.catering.identity.DTO;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tn.com.catering.identity.entities.QuoteKind;

/**
 * Optional context supplied when converting a panier into an order or a demande
 * de devis.
 *
 * <p>Every field may be omitted: the contact details default to the ones already
 * on the authenticated account, and a missing {@code kind} means a quote request.
 * An {@link QuoteKind#ORDER} additionally needs a phone and a delivery city,
 * which the service enforces after applying the account defaults.
 */
public record QuoteSubmitRequest(
        @Size(max = 200) String contactName,
        @Size(max = 180) String companyName,
        /** Required: the service refuses a demande without it. */
        @Pattern(regexp = TAX_ID, message = "Ce matricule fiscal n'est pas valide.") String taxId,
        @Size(max = 30) String contactPhone,
        @Size(max = 120) String deliveryCity,
        @Size(max = 2000) String message,
        QuoteKind kind) {

    /**
     * A Tunisian matricule fiscal as people write it: "1234567/A/M/000",
     * "1234567AAM000", with spaces, dots or dashes. Only its shape is checked.
     */
    public static final String TAX_ID = "^$|^[0-9A-Za-z][0-9A-Za-z /.-]{5,38}$";
}
