package tn.com.catering.identity.quoteagent;

import java.util.UUID;

/** A demande de devis was saved; the quote agent drafts its answer once the transaction commits. */
public record QuoteSubmittedEvent(UUID quoteId) {}
