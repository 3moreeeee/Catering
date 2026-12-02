package tn.com.catering.identity.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * A frozen line of a submitted quote.
 *
 * <p>The product name and unit price are stored as columns, not read through the
 * association, so the document stays truthful after the catalogue changes. The
 * {@code product} link is kept nullable and for reference only - a product may
 * later be deactivated, and that must not invalidate historical quotes.
 */
@Entity
@Table(name = "quote_lines")
public class QuoteLine {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "quote_id", nullable = false)
    private Quote quote;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id")
    private Product product;

    @Column(name = "product_source_id", nullable = false, length = 120)
    private String productSourceId;

    @Column(name = "product_name", nullable = false, length = 255)
    private String productName;

    @Column(name = "supplier_reference", length = 120)
    private String supplierReference;

    @Column(name = "format_value", length = 160)
    private String formatValue;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "unit_price", precision = 10, scale = 3)
    private BigDecimal unitPrice;

    @Column(name = "line_total", precision = 12, scale = 3)
    private BigDecimal lineTotal;

    // Frozen pack terms of a PACK_ONLY line; null for a unit line and for every
    // line submitted before pack pricing existed. quantity then counts packs and
    // unitPrice is the price of one pack.

    @Column(name = "sale_mode", length = 20)
    private String saleMode;

    @Column(name = "pack_quantity")
    private Integer packQuantity;

    @Column(name = "piece_price", precision = 10, scale = 3)
    private BigDecimal piecePrice;

    @Column(name = "unit_label", length = 20)
    private String unitLabel;

    /** Where the price came from: the catalogue, or a named row of a price list (set by the quote agent). */
    @Column(name = "price_source", length = 300)
    private String priceSource;

    protected QuoteLine() {}

    public QuoteLine(CartItem item) {
        this.product = item.getProduct();
        this.productSourceId = item.getProduct().getSourceId();
        this.productName = item.getProduct().getNameFr();
        this.supplierReference = item.getProduct().getSupplierReference();
        this.formatValue = item.getFormatValue();
        this.quantity = item.getQuantity();
        this.unitPrice = item.getUnitPrice();
        this.lineTotal = item.lineTotal();
        if (item.getProduct().isPackOnly()) {
            this.saleMode = item.getProduct().getSaleMode().name();
            this.packQuantity = item.packQuantity();
            this.piecePrice = item.piecePrice();
            this.unitLabel = item.unitLabel();
        }
    }

    public String getSaleMode() { return saleMode; }
    public Integer getPackQuantity() { return packQuantity; }
    public BigDecimal getPiecePrice() { return piecePrice; }
    public String getUnitLabel() { return unitLabel; }
    public String getPriceSource() { return priceSource; }
    public void setPriceSource(String priceSource) { this.priceSource = priceSource; }

    /**
     * Prices an unpriced line from a price list, whose prices are per piece: a
     * pack line costs the piece price times the pieces in a pack.
     */
    public void applyPiecePrice(BigDecimal piece, String source) {
        BigDecimal perSoldUnit = packQuantity == null ? piece : piece.multiply(BigDecimal.valueOf(packQuantity));
        if (packQuantity != null) this.piecePrice = piece;
        this.unitPrice = perSoldUnit.setScale(3, java.math.RoundingMode.HALF_UP);
        this.lineTotal = this.unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(3, java.math.RoundingMode.HALF_UP);
        this.priceSource = source;
    }

    /**
     * The administrator's correction before the devis PDF: the wording, the
     * quantity (lots on a lot line) and the price of what is sold (one lot on
     * a lot line). A null price leaves the line "à confirmer".
     */
    public void adminEdit(String name, int quantity, BigDecimal price) {
        boolean priceChanged = price == null ? unitPrice != null
                : unitPrice == null || price.compareTo(unitPrice) != 0;
        this.productName = name;
        this.quantity = quantity;
        if (price == null) {
            this.unitPrice = null;
            this.lineTotal = null;
            if (packQuantity != null) this.piecePrice = null;
            this.priceSource = null;
            return;
        }
        this.unitPrice = price.setScale(3, java.math.RoundingMode.HALF_UP);
        this.lineTotal = this.unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(3, java.math.RoundingMode.HALF_UP);
        if (packQuantity != null) {
            this.piecePrice = this.unitPrice.divide(BigDecimal.valueOf(packQuantity), 3, java.math.RoundingMode.HALF_UP);
        }
        if (priceChanged) this.priceSource = "Prix saisi par l'administrateur";
    }

    /** Forgets the catalogue's price: the quote agent prices every line from the price list alone. */
    public void clearPrice() {
        this.unitPrice = null;
        this.lineTotal = null;
        if (packQuantity != null) this.piecePrice = null;
        this.priceSource = null;
    }

    /** The checked price of what is sold (one lot on a lot line), with where it comes from. */
    public void applySoldUnitPrice(BigDecimal price, String source) {
        this.unitPrice = price.setScale(3, java.math.RoundingMode.HALF_UP);
        this.lineTotal = this.unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(3, java.math.RoundingMode.HALF_UP);
        this.piecePrice = packQuantity == null ? null
                : this.unitPrice.divide(BigDecimal.valueOf(packQuantity), 3, java.math.RoundingMode.HALF_UP);
        this.priceSource = source;
    }

    /** Pieces ordered on a pack line; null for a unit line. */
    public Long totalPieces() {
        return packQuantity == null ? null : (long) quantity * packQuantity;
    }

    public UUID getId() { return id; }
    public Quote getQuote() { return quote; }
    public void setQuote(Quote quote) { this.quote = quote; }
    public Product getProduct() { return product; }
    public String getProductSourceId() { return productSourceId; }
    public String getProductName() { return productName; }
    public String getSupplierReference() { return supplierReference; }
    public String getFormatValue() { return formatValue; }
    public int getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getLineTotal() { return lineTotal; }
}
