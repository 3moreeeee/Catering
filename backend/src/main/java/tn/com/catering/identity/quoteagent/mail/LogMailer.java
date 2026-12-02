package tn.com.catering.identity.quoteagent.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** No transport configured: the e-mail is written to the log and goes nowhere. */
class LogMailer implements Mailer {

    private static final Logger log = LoggerFactory.getLogger(LogMailer.class);

    @Override
    public void send(OutgoingMail mail) {
        log.info("E-mail not sent (no mail transport configured): to={} subject=\"{}\"", mail.to(), mail.subject());
    }

    @Override
    public String transport() { return "log"; }

    @Override
    public boolean deliversForReal() { return false; }
}
