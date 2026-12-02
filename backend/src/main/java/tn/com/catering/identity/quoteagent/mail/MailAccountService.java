package tn.com.catering.identity.quoteagent.mail;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;
import tn.com.catering.identity.common.ApiException;

/**
 * The sending accounts managed in the back office: add up to five, tick the
 * one the devis leave from, test each with a real e-mail.
 */
@Service
public class MailAccountService {

    public static final int MAX_ACCOUNTS = 5;

    public record AccountRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @Size(max = 200) String password,
            @Size(max = 120) String host,
            @Min(1) @Max(65535) Integer port) {}

    /** The password itself is never returned: only whether the server can still read it. */
    public record AccountResponse(
            UUID id,
            String email,
            String host,
            int port,
            boolean active,
            boolean passwordReadable,
            Instant lastTestAt,
            Boolean lastTestOk,
            String lastTestError) {}

    private final MailAccountRepository accounts;
    private final SecretCipher cipher;

    public MailAccountService(MailAccountRepository accounts, SecretCipher cipher) {
        this.accounts = accounts;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> list() {
        return accounts.findAllByOrderByCreatedAtAsc().stream().map(this::response).toList();
    }

    @Transactional
    public AccountResponse create(AccountRequest request) {
        requireCipher();
        if (accounts.count() >= MAX_ACCOUNTS) {
            throw new ApiException(HttpStatus.CONFLICT, "too_many_accounts",
                    "Cinq comptes au maximum : supprimez-en un avant d'en ajouter un autre.");
        }
        String email = request.email().strip().toLowerCase(Locale.ROOT);
        if (accounts.existsByEmailIgnoreCase(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "account_exists", "Ce compte est déjà dans la liste.");
        }
        if (request.password() == null || request.password().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "password_required", "Saisissez le mot de passe du compte.");
        }
        MailAccount account = new MailAccount();
        account.setEmail(email);
        applyServer(account, request);
        account.setPasswordCipher(cipher.encrypt(normalise(account, request.password())));
        // The first account starts sending at once: nothing else to choose from.
        account.setActive(accounts.findFirstByActiveTrue().isEmpty());
        return response(accounts.save(account));
    }

    /** An empty password keeps the stored one. */
    @Transactional
    public AccountResponse update(UUID id, AccountRequest request) {
        MailAccount account = require(id);
        String email = request.email().strip().toLowerCase(Locale.ROOT);
        if (!email.equalsIgnoreCase(account.getEmail()) && accounts.existsByEmailIgnoreCase(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "account_exists", "Ce compte est déjà dans la liste.");
        }
        account.setEmail(email);
        applyServer(account, request);
        if (request.password() != null && !request.password().isBlank()) {
            requireCipher();
            account.setPasswordCipher(cipher.encrypt(normalise(account, request.password())));
        }
        account.setUpdatedAt(Instant.now());
        return response(accounts.save(account));
    }

    @Transactional
    public void delete(UUID id) {
        accounts.delete(require(id));
    }

    /** The ticked account; every other one stops sending. */
    @Transactional
    public List<AccountResponse> activate(UUID id) {
        MailAccount chosen = require(id);
        for (MailAccount account : accounts.findAll()) {
            account.setActive(account.getId().equals(chosen.getId()));
        }
        return list();
    }

    /** Sends a short e-mail from this account, whether or not it is the active one, and keeps the outcome. */
    public AccountResponse test(UUID id, String to, String senderName) {
        MailAccount account = require(id);
        String text = "Ceci est un e-mail de test de l'agent devis.\n\nIl part de " + account.getEmail()
                + " : si vous le lisez, ce compte peut envoyer les devis.";
        String html = "<div style=\"font-family:Arial,Helvetica,sans-serif;font-size:15px;line-height:1.55\">"
                + HtmlUtils.htmlEscape(text).replace("\n", "<br>") + "</div>";
        try {
            RoutingMailer.forAccount(account, cipher).send(new Mailer.OutgoingMail(
                    List.of(to), senderName, null, "Test d'envoi — " + senderName, text, html));
        } catch (Mailer.MailException error) {
            account.recordTest(false, truncate(error.getMessage()));
            accounts.save(account);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "mail_failed", error.getMessage());
        }
        account.recordTest(true, null);
        return response(accounts.save(account));
    }

    // ---------------------------------------------------------------- helpers

    private void applyServer(MailAccount account, AccountRequest request) {
        account.setHost(request.host() == null || request.host().isBlank()
                ? MailAccount.GMAIL_HOST : request.host().strip().toLowerCase(Locale.ROOT));
        account.setPort(request.port() == null ? 587 : request.port());
    }

    /** Google shows app passwords in four groups of four letters; the spaces are not part of it. */
    private static String normalise(MailAccount account, String password) {
        if (!account.isGmail()) return password;
        String compact = password.replaceAll("\\s+", "");
        if (!compact.matches("[A-Za-z]{16}")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_app_password",
                    "Pour Gmail, collez le mot de passe d'application de 16 lettres "
                    + "(compte Google > Sécurité > Mots de passe des applications), pas le mot de passe habituel.");
        }
        return compact;
    }

    private void requireCipher() {
        if (!cipher.available()) {
            throw new ApiException(HttpStatus.CONFLICT, "mail_secret_missing",
                    "Le serveur n'a pas de clé de chiffrement (MAIL_SECRET_KEY ou APP_JWT_SECRET) : "
                    + "impossible d'enregistrer un mot de passe.");
        }
    }

    private MailAccount require(UUID id) {
        return accounts.findById(id).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "account_not_found", "Compte introuvable."));
    }

    private AccountResponse response(MailAccount a) {
        return new AccountResponse(a.getId(), a.getEmail(), a.getHost(), a.getPort(), a.isActive(),
                cipher.decrypt(a.getPasswordCipher()) != null, a.getLastTestAt(), a.getLastTestOk(),
                a.getLastTestError());
    }

    private static String truncate(String value) {
        if (value == null) return "Erreur inconnue.";
        return value.length() > 480 ? value.substring(0, 480) + "…" : value;
    }
}
