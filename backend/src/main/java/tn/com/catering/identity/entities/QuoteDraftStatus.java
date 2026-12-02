package tn.com.catering.identity.entities;

/**
 * Where the quote agent's e-mail stands. A quote submitted before the agent
 * existed has no draft at all (null), which reads as {@link #NONE}.
 */
public enum QuoteDraftStatus {
    /** No draft asked for: the agent is switched off, or the quote predates it. */
    NONE,
    /** The agent is pricing the lines and writing. */
    PENDING,
    /** Written, waiting for an administrator to read, correct and send it. */
    READY,
    /** The agent could not write it; the error says why and it can be retried. */
    FAILED,
    /** Sent to the client. */
    SENT
}
