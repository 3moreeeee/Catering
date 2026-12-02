package tn.com.catering.identity.quoteagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tn.com.catering.identity.quoteagent.mail.MailAccount;
import tn.com.catering.identity.quoteagent.mail.MailAccountRepository;

/**
 * The sending accounts of the back office: added with an encrypted password,
 * one ticked at a time, the ticked one used by the agent, each testable.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mail-accounts-test;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.jwt.secret=test-only-secret-that-is-longer-than-thirty-two-characters",
        "app.admin.email=admin@fk.test",
        "app.admin.password=AdminPassword123!",
        "app.catalog.seed-on-startup=false",
        "app.catalog.reconcile-on-startup=false",
        "app.mail.transport=log"
})
@AutoConfigureMockMvc
class MailAccountIntegrationTest {

    private static final String BASE = "/api/admin/quote-agent/mail-accounts";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MailAccountRepository accounts;

    private Cookie admin;

    @BeforeEach
    void reset() throws Exception {
        accounts.deleteAll();
        admin = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin@fk.test\",\"password\":\"AdminPassword123!\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("FK_SESSION");
    }

    @Test
    void accountsAreAddedEncryptedTickedOneAtATimeAndDriveTheAgent() throws Exception {
        // Without an account the environment decides: here, nothing is sent.
        mvc.perform(get("/api/admin/quote-agent/status").cookie(admin))
                .andExpect(jsonPath("$.mailTransport").value("log"))
                .andExpect(jsonPath("$.mailDelivers").value(false));

        // A Gmail account needs the 16-letter app password, not the usual one.
        add("{\"email\":\"ventes@gmail.com\",\"password\":\"MyUsualPassword1\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_app_password"));

        // Google shows it in groups of four: the spaces are dropped.
        String first = id(add("{\"email\":\"Ventes@Gmail.com\",\"password\":\"abcd efgh ijkl mnop\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("ventes@gmail.com"))
                .andExpect(jsonPath("$.host").value("smtp.gmail.com"))
                .andExpect(jsonPath("$.port").value(587))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.passwordReadable").value(true))
                .andExpect(jsonPath("$.password").doesNotExist()));
        MailAccount stored = accounts.findAll().get(0);
        assertThat(stored.getPasswordCipher()).startsWith("v1:").doesNotContain("abcdefghijklmnop");

        String second = id(add("{\"email\":\"hela@gmail.com\",\"password\":\"qrstuvwxyzabcdef\"}")
                .andExpect(jsonPath("$.active").value(false)));
        add("{\"email\":\"hela@gmail.com\",\"password\":\"qrstuvwxyzabcdef\"}")
                .andExpect(status().isConflict());

        // The ticked account is the agent's sender.
        mvc.perform(post(BASE + "/" + second + "/activate").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].active").value(false))
                .andExpect(jsonPath("$[1].active").value(true));
        mvc.perform(get("/api/admin/quote-agent/status").cookie(admin))
                .andExpect(jsonPath("$.mailTransport").value("gmail"))
                .andExpect(jsonPath("$.mailDelivers").value(true))
                .andExpect(jsonPath("$.mailFrom").value("hela@gmail.com"));

        // An empty password keeps the stored one; another server can be set.
        mvc.perform(put(BASE + "/" + first).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ventes@catering.com.tn\",\"password\":\"\",\"host\":\"127.0.0.1\",\"port\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ventes@catering.com.tn"))
                .andExpect(jsonPath("$.host").value("127.0.0.1"))
                .andExpect(jsonPath("$.passwordReadable").value(true));

        // A failed test says why and is remembered.
        mvc.perform(post(BASE + "/" + first + "/test").cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"owner@fk.test\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("mail_failed"));
        mvc.perform(get(BASE).cookie(admin))
                .andExpect(jsonPath("$[0].lastTestOk").value(false))
                .andExpect(jsonPath("$[0].lastTestError").isNotEmpty());

        mvc.perform(delete(BASE + "/" + second).cookie(admin)).andExpect(status().isNoContent());
        mvc.perform(get("/api/admin/quote-agent/status").cookie(admin))
                .andExpect(jsonPath("$.mailTransport").value("log"));
    }

    @Test
    void onlyAdministratorsSeeTheAccounts() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    }

    private org.springframework.test.web.servlet.ResultActions add(String body) throws Exception {
        return mvc.perform(post(BASE).cookie(admin).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String id(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        JsonNode node = json.readTree(actions.andReturn().getResponse().getContentAsString());
        return node.get("id").asText();
    }
}
