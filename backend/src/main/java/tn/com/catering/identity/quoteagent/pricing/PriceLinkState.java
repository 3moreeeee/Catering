package tn.com.catering.identity.quoteagent.pricing;

/** Where a catalogue product's devis price comes from. */
public enum PriceLinkState {
    /** Not checked yet: a devis leaves it "à confirmer". */
    PENDING,
    /** Paired with a line of the price-list PDF, checked by an administrator. */
    CONFIRMED,
    /** Not in the PDF: the administrator typed its price. */
    MANUAL,
    /** Priced case by case: always "sur demande" in a devis. */
    ON_REQUEST
}
