package tn.com.catering.identity.DTO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * A demande de devis sent without an account: the panier the visitor built in
 * their browser, and the details the commercial team needs to answer it.
 *
 * <p>Prices are never taken from the request. Each line names a product and a
 * quantity, and the server prices it from the catalogue, exactly as it would
 * for a signed-in buyer's panier.
 *
 * <p>{@code website} is a honeypot: the field is hidden from people, so a value
 * in it means a form-filling robot and the request is refused.
 */
public record GuestQuoteRequest(
        @NotBlank(message = "Votre nom est obligatoire.")
        @Size(max = 200) String contactName,

        @Size(max = 180) String companyName,

        @NotBlank(message = "Votre matricule fiscal est obligatoire.")
        @Pattern(regexp = QuoteSubmitRequest.TAX_ID, message = "Ce matricule fiscal n'est pas valide.")
        String taxId,

        @NotBlank(message = "Votre e-mail est obligatoire.")
        @Email(message = "Cet e-mail n'est pas valide.")
        @Size(max = 254) String contactEmail,

        @NotBlank(message = "Votre téléphone est obligatoire.")
        @Pattern(regexp = "^[+0-9][0-9 .()/-]{5,28}$", message = "Ce numéro de téléphone n'est pas valide.")
        String contactPhone,

        @Size(max = 120) String deliveryCity,

        @Size(max = 2000) String message,

        @NotEmpty(message = "Votre panier est vide.")
        @Size(max = 100, message = "Un devis compte au plus 100 lignes.")
        List<@Valid CartItemRequest> items,

        @Size(max = 200) String website) {}
