package tn.com.catering.identity.quoteagent;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tn.com.catering.identity.entities.Quote;
import tn.com.catering.identity.entities.QuoteLine;

/**
 * Draws the devis PDF: the company and the client, one row per article, the
 * totals with the VAT, and the terms. This is a first layout, to be replaced
 * by the company's own devis model; the figures all come from the quote as
 * the administrator left it.
 */
@Component
public class QuotePdfRenderer {

    public record Terms(BigDecimal vatRate, int validityDays, String notes, BigDecimal discountRate) {

        public Terms(BigDecimal vatRate, int validityDays, String notes) {
            this(vatRate, validityDays, notes, BigDecimal.ZERO);
        }

        public Terms {
            if (discountRate == null) discountRate = BigDecimal.ZERO;
        }
    }

    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d[\\d .]{7,}\\d");

    private static final float W = PDRectangle.A4.getWidth();
    private static final float H = PDRectangle.A4.getHeight();
    private static final float M = 42;
    private static final float BOTTOM = 70;

    private static final Color GREEN = new Color(31, 138, 70);
    private static final Color INK = new Color(29, 42, 36);
    private static final Color MUTED = new Color(96, 110, 104);
    private static final Color ROW = new Color(243, 247, 244);
    private static final Color LINE = new Color(214, 224, 218);

    private static final PDFont REGULAR = PDType1Font.HELVETICA;
    private static final PDFont BOLD = PDType1Font.HELVETICA_BOLD;

    /** Column edges of the articles table: designation, quantity, unit, unit price, total. */
    private static final float[] COL = {M, M + 235, M + 275, M + 367, M + 439, W - M};

    public byte[] render(Quote quote, QuoteAgentSettings settings, Terms terms) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            Pen pen = new Pen(doc);
            pen.newPage();
            float y = header(pen, quote, settings, terms);
            y = table(pen, quote, y - 26);
            y = totals(pen, quote, terms, y - 14);
            conditions(pen, quote, terms, y - 26);
            pen.close();
            footers(doc, settings);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    public static String fileName(Quote quote) {
        return "Devis-" + quote.getReference() + ".pdf";
    }

    // ------------------------------------------------------------------ parts

    private float header(Pen pen, Quote quote, QuoteAgentSettings settings, Terms terms) throws IOException {
        float top = H - M;
        PDImageXObject logo = logo(pen.doc);
        float logoBottom = top;
        if (logo != null) {
            float width = 150;
            float height = width * logo.getHeight() / logo.getWidth();
            pen.cs.drawImage(logo, M, top - height, width, height);
            logoBottom = top - height;
        }

        Instant now = Instant.now();
        pen.right(BOLD, 26, W - M, top - 22, "DEVIS", GREEN);
        pen.right(BOLD, 10, W - M, top - 40, "N° " + quote.getReference(), INK);
        pen.right(REGULAR, 9, W - M, top - 54, "Date : " + DAY.format(now.atZone(TUNIS)), MUTED);
        pen.right(REGULAR, 9, W - M, top - 66, "Valable jusqu'au : "
                + DAY.format(now.atZone(TUNIS).plusDays(terms.validityDays())), MUTED);

        // The company, under its logo.
        float y = logoBottom - 18;
        String company = settings.getSenderName() == null ? "Société Ferid Khemakhem" : settings.getSenderName();
        pen.text(BOLD, 10, M, y, company, INK);
        y -= 13;
        pen.text(REGULAR, 8.5f, M, y, "Importation et distribution : alimentaire, emballages, hygiène, MONIN", MUTED);
        String phone = phone(settings.getSignature());
        if (phone != null) {
            y -= 12;
            pen.text(REGULAR, 8.5f, M, y, "Tél. " + phone, MUTED);
        }
        if (settings.getReplyTo() != null && !settings.getReplyTo().isBlank()) {
            y -= 12;
            pen.text(REGULAR, 8.5f, M, y, settings.getReplyTo(), MUTED);
        }

        // The client, in a box on the right.
        List<String[]> client = new ArrayList<>();
        if (quote.getCompanyName() != null && !quote.getCompanyName().isBlank()) client.add(new String[] {"b", quote.getCompanyName()});
        if (quote.getContactName() != null && !quote.getContactName().isBlank()) {
            client.add(new String[] {client.isEmpty() ? "b" : "r", quote.getContactName()});
        }
        if (quote.getTaxId() != null && !quote.getTaxId().isBlank()) {
            client.add(new String[] {"r", "Matricule fiscal : " + quote.getTaxId()});
        }
        if (quote.getContactEmail() != null) client.add(new String[] {"r", quote.getContactEmail()});
        if (quote.getContactPhone() != null && !quote.getContactPhone().isBlank()) client.add(new String[] {"r", quote.getContactPhone()});
        if (quote.getDeliveryCity() != null && !quote.getDeliveryCity().isBlank()) {
            client.add(new String[] {"r", "Livraison : " + quote.getDeliveryCity()});
        }
        float boxX = 330;
        float boxTop = top - 84;
        float boxHeight = 26 + client.size() * 12.5f;
        pen.fill(boxX, boxTop - boxHeight, W - M - boxX, boxHeight, ROW);
        pen.fill(boxX, boxTop - boxHeight, 3, boxHeight, GREEN);
        pen.text(BOLD, 7.5f, boxX + 12, boxTop - 14, "CLIENT", GREEN);
        float cy = boxTop - 28;
        for (String[] entry : client) {
            pen.text("b".equals(entry[0]) ? BOLD : REGULAR, 9, boxX + 12, cy,
                    pen.fit("b".equals(entry[0]) ? BOLD : REGULAR, 9, entry[1], W - M - boxX - 24), INK);
            cy -= 12.5f;
        }
        return Math.min(y, boxTop - boxHeight);
    }

    private float table(Pen pen, Quote quote, float y) throws IOException {
        y = tableHead(pen, y);
        boolean shaded = false;
        for (QuoteLine line : quote.getLines()) {
            String name = line.getProductName();
            if (line.getFormatValue() != null && !name.contains(line.getFormatValue())) {
                name += " (" + line.getFormatValue() + ")";
            }
            List<String> words = pen.wrap(REGULAR, 9, name, COL[1] - COL[0] - 12);
            List<String> unit = pen.wrap(REGULAR, 8.5f, unit(line), COL[3] - COL[2] - 8);
            int lines = Math.max(words.size(), unit.size());
            float height = lines * 11 + 10;
            if (y - height < BOTTOM) {
                pen.newPage();
                y = tableHead(pen, H - M);
                shaded = false;
            }
            if (shaded) pen.fill(M, y - height, W - 2 * M, height, ROW);
            shaded = !shaded;
            float baseline = y - 14;
            for (int i = 0; i < words.size(); i++) pen.text(REGULAR, 9, COL[0] + 6, baseline - i * 11, words.get(i), INK);
            pen.right(REGULAR, 9, COL[2] - 6, baseline, String.valueOf(line.getQuantity()), INK);
            for (int i = 0; i < unit.size(); i++) pen.text(REGULAR, 8.5f, COL[2] + 6, baseline - i * 11, unit.get(i), MUTED);
            if (line.getUnitPrice() == null) {
                pen.right(REGULAR, 8.5f, COL[4] - 6, baseline, "à confirmer", MUTED);
                pen.right(REGULAR, 9, COL[5] - 6, baseline, "—", MUTED);
            } else {
                pen.right(REGULAR, 9, COL[4] - 6, baseline, money(line.getUnitPrice()), INK);
                pen.right(BOLD, 9, COL[5] - 6, baseline, money(line.getLineTotal()), INK);
            }
            y -= height;
        }
        pen.line(M, y, W - M, y, LINE);
        return y;
    }

    private float tableHead(Pen pen, float y) throws IOException {
        pen.fill(M, y - 20, W - 2 * M, 20, GREEN);
        float baseline = y - 13.5f;
        pen.text(BOLD, 8.5f, COL[0] + 6, baseline, "Désignation", Color.WHITE);
        pen.right(BOLD, 8.5f, COL[2] - 6, baseline, "Qté", Color.WHITE);
        pen.text(BOLD, 8.5f, COL[2] + 6, baseline, "Unité", Color.WHITE);
        pen.right(BOLD, 8.5f, COL[4] - 6, baseline, "P.U. HT", Color.WHITE);
        pen.right(BOLD, 8.5f, COL[5] - 6, baseline, "Total HT", Color.WHITE);
        return y - 20;
    }

    private float totals(Pen pen, Quote quote, Terms terms, float y) throws IOException {
        DevisTotals totals = DevisTotals.of(quote.getTotalAmount(), terms.discountRate(), terms.vatRate());
        // With a discount, two more rows: the discount itself and the net total it leaves.
        float extra = totals.discounted() ? 32 : 0;
        if (y - 70 - extra < BOTTOM) {
            pen.newPage();
            y = H - M;
        }
        float x = W - M - 210;
        float row = y - 12;
        pen.text(REGULAR, 9.5f, x + 10, row, totals.discounted() ? "Total HT brut" : "Total HT", INK);
        pen.right(REGULAR, 9.5f, W - M - 10, row, money(totals.gross()), INK);
        if (totals.discounted()) {
            row -= 16;
            pen.text(BOLD, 9.5f, x + 10, row, "Remise " + DevisTotals.percent(totals.discountRate()) + " %", GREEN);
            pen.right(BOLD, 9.5f, W - M - 10, row, "- " + money(totals.discount()), GREEN);
            row -= 16;
            pen.text(REGULAR, 9.5f, x + 10, row, "Total HT net", INK);
            pen.right(REGULAR, 9.5f, W - M - 10, row, money(totals.net()), INK);
        }
        row -= 16;
        pen.text(REGULAR, 9.5f, x + 10, row, "TVA " + totals.vatRate().stripTrailingZeros().toPlainString() + " %", INK);
        pen.right(REGULAR, 9.5f, W - M - 10, row, money(totals.vat()), INK);
        float band = row - 30;
        pen.fill(x, band, 210, 22, GREEN);
        pen.text(BOLD, 10.5f, x + 10, band + 7.5f, "Total TTC", Color.WHITE);
        pen.right(BOLD, 10.5f, W - M - 10, band + 7.5f, money(totals.ttc()) + " TND", Color.WHITE);
        if (quote.isHasUnpricedLines()) {
            pen.right(REGULAR, 8, W - M, band - 12, "Hors articles dont le prix reste à confirmer.", MUTED);
            return band - 12;
        }
        return band;
    }

    private void conditions(Pen pen, Quote quote, Terms terms, float y) throws IOException {
        List<String> items = new ArrayList<>();
        items.add("Offre valable " + terms.validityDays() + " jours, sous réserve de disponibilité des articles.");
        items.add("Prix en dinars tunisiens (TND), hors taxes ; TVA indiquée ci-dessus.");
        if (quote.isHasUnpricedLines()) {
            items.add("Les articles « à confirmer » seront chiffrés par notre équipe dans les plus brefs délais.");
        }
        if (terms.notes() != null && !terms.notes().isBlank()) {
            for (String note : terms.notes().strip().split("\\R")) {
                if (!note.isBlank()) items.add(note.strip());
            }
        }
        if (y - 30 < BOTTOM) {
            pen.newPage();
            y = H - M;
        }
        pen.text(BOLD, 9.5f, M, y, "Conditions", GREEN);
        y -= 15;
        for (String item : items) {
            List<String> wrapped = pen.wrap(REGULAR, 8.5f, item, W - 2 * M - 12);
            if (y - wrapped.size() * 11 < BOTTOM) {
                pen.newPage();
                y = H - M;
            }
            pen.text(REGULAR, 8.5f, M, y, "•", GREEN);
            for (String part : wrapped) {
                pen.text(REGULAR, 8.5f, M + 10, y, part, INK);
                y -= 11;
            }
            y -= 2;
        }
        if (y - 40 > BOTTOM) {
            y -= 26;
            pen.text(BOLD, 9, W - M - 170, y, "Bon pour accord", INK);
            pen.text(REGULAR, 8, W - M - 170, y - 12, "Date, cachet et signature du client", MUTED);
        }
    }

    private void footers(PDDocument doc, QuoteAgentSettings settings) throws IOException {
        int count = doc.getNumberOfPages();
        String company = settings.getSenderName() == null ? "Société Ferid Khemakhem" : settings.getSenderName();
        String phone = phone(settings.getSignature());
        for (int i = 0; i < count; i++) {
            PDPage page = doc.getPage(i);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                Pen pen = new Pen(doc, cs);
                pen.line(M, 46, W - M, 46, LINE);
                pen.text(REGULAR, 7.5f, M, 34, company + (phone == null ? "" : " — Tél. " + phone), MUTED);
                pen.right(REGULAR, 7.5f, W - M, 34, "Page " + (i + 1) + " / " + count, MUTED);
            }
        }
    }

    // --------------------------------------------------------------- helpers

    private static String unit(QuoteLine line) {
        if (line.getPackQuantity() != null) {
            return "lot de " + line.getPackQuantity() + " "
                    + QuoteDraftComposer.unitName(line.getUnitLabel(), line.getPackQuantity());
        }
        return line.getUnitLabel() == null ? "unité" : QuoteDraftComposer.unitName(line.getUnitLabel(), 1);
    }

    static String money(BigDecimal amount) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols();
        symbols.setDecimalSeparator(',');
        symbols.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0.000", symbols).format(amount.setScale(3, RoundingMode.HALF_UP));
    }

    static String phone(String signature) {
        if (signature == null) return null;
        Matcher matcher = PHONE.matcher(signature);
        return matcher.find() ? matcher.group().strip() : null;
    }

    private static PDImageXObject logo(PDDocument doc) {
        try (InputStream in = new ClassPathResource("devis-logo.png").getInputStream()) {
            return PDImageXObject.createFromByteArray(doc, in.readAllBytes(), "logo");
        } catch (IOException | IllegalArgumentException missing) {
            return null;
        }
    }

    /** Writes on the current page and opens the next one; keeps text inside what the standard fonts can print. */
    private static final class Pen {
        final PDDocument doc;
        PDPageContentStream cs;
        private final Map<Character, Boolean> printable = new HashMap<>();

        Pen(PDDocument doc) {
            this.doc = doc;
        }

        Pen(PDDocument doc, PDPageContentStream cs) {
            this.doc = doc;
            this.cs = cs;
        }

        void newPage() throws IOException {
            close();
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            cs = new PDPageContentStream(doc, page);
        }

        void close() throws IOException {
            if (cs != null) cs.close();
            cs = null;
        }

        void text(PDFont font, float size, float x, float y, String value, Color color) throws IOException {
            cs.beginText();
            cs.setFont(font, size);
            cs.setNonStrokingColor(color);
            cs.newLineAtOffset(x, y);
            cs.showText(safe(value));
            cs.endText();
        }

        void right(PDFont font, float size, float xRight, float y, String value, Color color) throws IOException {
            text(font, size, xRight - width(font, size, value), y, value, color);
        }

        void fill(float x, float y, float w, float h, Color color) throws IOException {
            cs.setNonStrokingColor(color);
            cs.addRect(x, y, w, h);
            cs.fill();
        }

        void line(float x1, float y1, float x2, float y2, Color color) throws IOException {
            cs.setStrokingColor(color);
            cs.setLineWidth(0.8f);
            cs.moveTo(x1, y1);
            cs.lineTo(x2, y2);
            cs.stroke();
        }

        float width(PDFont font, float size, String value) throws IOException {
            return font.getStringWidth(safe(value)) / 1000 * size;
        }

        /** The words of a text, in lines no wider than the space given; a word too long is cut. */
        List<String> wrap(PDFont font, float size, String value, float max) throws IOException {
            List<String> lines = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            for (String word : safe(value).split("\\s+")) {
                String candidate = current.isEmpty() ? word : current + " " + word;
                if (width(font, size, candidate) <= max) {
                    current.setLength(0);
                    current.append(candidate);
                    continue;
                }
                if (!current.isEmpty()) lines.add(current.toString());
                current.setLength(0);
                current.append(fit(font, size, word, max));
            }
            if (!current.isEmpty()) lines.add(current.toString());
            return lines.isEmpty() ? List.of("") : lines;
        }

        String fit(PDFont font, float size, String value, float max) throws IOException {
            String text = safe(value);
            if (width(font, size, text) <= max) return text;
            while (text.length() > 1 && width(font, size, text + "…") > max) text = text.substring(0, text.length() - 1);
            return text + "…";
        }

        String safe(String value) {
            if (value == null) return "";
            StringBuilder out = new StringBuilder(value.length());
            for (char c : value.replace(' ', ' ').replace(' ', ' ').replace(' ', ' ')
                    .replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').toCharArray()) {
                out.append(printable.computeIfAbsent(c, Pen::encodable) ? c : '?');
            }
            return out.toString();
        }

        private static boolean encodable(char c) {
            try {
                REGULAR.encode(String.valueOf(c));
                return true;
            } catch (IOException | IllegalArgumentException unsupported) {
                return false;
            }
        }
    }
}
