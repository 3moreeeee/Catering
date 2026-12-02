package tn.com.catering.identity.quoteagent;

import java.util.UUID;

/** A new demande was priced and drafted (with its PDF when it could be drawn): the team is alerted. */
public record QuoteDraftedEvent(UUID quoteId) {}
