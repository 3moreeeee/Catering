/**
 * Whether the storefront shows prices.
 *
 * The owner asked for a catalogue without prices: every buyer asks for a quote.
 * Turning this back to `true` restores every price exactly as it was (cards,
 * product page, vitrine, offers, panier); nothing else needs to change.
 * The back office always shows prices, whatever this says.
 */
export const SHOW_PRICES = false;

/**
 * Whether buyers can build a panier. It stays on without prices: the panier is
 * then a list of products and quantities that leaves as a quote request.
 */
export const SHOW_CART = true;
