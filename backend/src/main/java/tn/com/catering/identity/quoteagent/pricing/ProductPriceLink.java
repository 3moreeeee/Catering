package tn.com.catering.identity.quoteagent.pricing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * How a catalogue product is priced in a devis, checked once by an
 * administrator in "Prix des produits": paired with a line of the price-list
 * PDF, given a price by hand, or priced on request. The agent's proposal
 * waits here until it is confirmed.
 */
@Entity
@Table(name = "product_price_links")
public class ProductPriceLink {

    @Id
    @Column(name = "product_id")
    private UUID productId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PriceLinkState state = PriceLinkState.PENDING;

    /** The confirmed line ({@link PriceMatcher#key}), with what it said when it was confirmed. */
    @Column(name = "row_key", length = 600)
    private String rowKey;

    @Column(name = "row_label", length = 300)
    private String rowLabel;

    /** Further lines added to the first (the lid sold with a cup), one key per line. */
    @Column(name = "extra_keys", length = 2000)
    private String extraKeys;

    @Enumerated(EnumType.STRING)
    @Column(name = "price_basis", length = 12)
    private PriceMatcher.PriceBasis priceBasis;

    @Enumerated(EnumType.STRING)
    @Column(name = "proposal_basis", length = 12)
    private PriceMatcher.PriceBasis proposalBasis;

    /** A price typed by the administrator: one piece, bottle or unit, excluding VAT. */
    @Column(name = "manual_price", precision = 12, scale = 3)
    private BigDecimal manualPrice;

    /** The agent's proposal, until it is confirmed or replaced. */
    @Column(name = "proposal_key", length = 600)
    private String proposalKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "proposal_source", length = 10)
    private PriceMatcher.Source proposalSource;

    @Column(name = "proposed_at")
    private Instant proposedAt;

    /** Why a confirmed pairing went back to "à vérifier" (its line left the PDF). */
    @Column(length = 300)
    private String note;

    @Column(name = "checked_at")
    private Instant checkedAt;

    @Column(name = "checked_by", length = 64)
    private String checkedBy;

    protected ProductPriceLink() {}

    public ProductPriceLink(UUID productId) {
        this.productId = productId;
    }

    public UUID getProductId() { return productId; }
    public PriceLinkState getState() { return state; }
    public String getRowKey() { return rowKey; }
    public String getRowLabel() { return rowLabel; }
    public java.util.List<String> getExtraKeys() {
        return extraKeys == null || extraKeys.isBlank() ? java.util.List.of() : java.util.List.of(extraKeys.split("\n"));
    }
    /** Every confirmed line: the first, then the extras. */
    public java.util.List<String> getRowKeys() {
        java.util.List<String> keys = new java.util.ArrayList<>();
        if (rowKey != null) keys.add(rowKey);
        keys.addAll(getExtraKeys());
        return keys;
    }
    public PriceMatcher.PriceBasis getPriceBasis() { return priceBasis; }
    public PriceMatcher.PriceBasis getProposalBasis() { return proposalBasis; }
    public void setProposalBasis(PriceMatcher.PriceBasis basis) { this.proposalBasis = basis; }
    public BigDecimal getManualPrice() { return manualPrice; }
    public String getProposalKey() { return proposalKey; }
    public PriceMatcher.Source getProposalSource() { return proposalSource; }
    public Instant getProposedAt() { return proposedAt; }
    public String getNote() { return note; }
    public Instant getCheckedAt() { return checkedAt; }
    public String getCheckedBy() { return checkedBy; }

    public void propose(String key, PriceMatcher.Source source) {
        this.proposalKey = key;
        this.proposalSource = source;
        this.proposedAt = Instant.now();
    }

    public void confirmRow(String key, String label, String by) {
        confirmRows(java.util.List.of(key), label, null, by);
    }

    public void confirmRows(java.util.List<String> keys, String label, PriceMatcher.PriceBasis basis, String by) {
        this.state = PriceLinkState.CONFIRMED;
        this.rowKey = keys.get(0);
        this.extraKeys = keys.size() > 1 ? String.join("\n", keys.subList(1, keys.size())) : null;
        this.rowLabel = label;
        this.priceBasis = basis;
        this.manualPrice = null;
        checked(by);
    }

    public void setManual(BigDecimal price, String by) {
        this.state = PriceLinkState.MANUAL;
        this.manualPrice = price;
        this.extraKeys = null;
        this.priceBasis = null;
        this.rowKey = null;
        this.rowLabel = null;
        checked(by);
    }

    public void setOnRequest(String by) {
        this.state = PriceLinkState.ON_REQUEST;
        this.manualPrice = null;
        this.extraKeys = null;
        this.priceBasis = null;
        this.rowKey = null;
        this.rowLabel = null;
        checked(by);
    }

    /** Back to "à vérifier", for example when the confirmed line is no longer in the PDF. */
    public void reopen(String why) {
        this.state = PriceLinkState.PENDING;
        this.note = why;
        this.checkedAt = null;
        this.checkedBy = null;
    }

    private void checked(String by) {
        this.note = null;
        this.checkedAt = Instant.now();
        this.checkedBy = by;
    }
}
