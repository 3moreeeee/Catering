package tn.com.catering.identity.quoteagent.pricing;

import jakarta.annotation.PreDestroy;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import tn.com.catering.identity.aiimport.PriceListRow;
import tn.com.catering.identity.aiimport.PriceListsChangedEvent;
import tn.com.catering.identity.common.ApiException;
import tn.com.catering.identity.entities.Product;
import tn.com.catering.identity.quoteagent.QuoteAgentEnvironment;
import tn.com.catering.identity.quoteagent.QuoteAgentSettings;
import tn.com.catering.identity.quoteagent.QuoteAgentSettingsRepository;
import tn.com.catering.identity.repositories.ProductRepository;

/**
 * "Prix des produits": every catalogue product, paired once with its line of
 * the price-list PDF and checked by an administrator. The agent proposes the
 * pairings in the background (sure ones by their words, the others with the
 * model); nothing is used in a devis until it is confirmed.
 */
@Service
public class PriceLinkService {

    private static final Logger log = LoggerFactory.getLogger(PriceLinkService.class);
    /** The model's free tier allows about thirty requests a minute. */
    private static final long AI_PAUSE_MS = 2200;

    public enum Action { CONFIRM_ROW, MANUAL, ON_REQUEST, RESET }

    /**
     * A decision on one product. To confirm: the main line, optional further
     * lines (a lid), and the basis; a missing basis is the one nearest the
     * site's price. By hand: the price of one piece, bottle or unit.
     */
    public record DecisionRequest(
            @NotNull Action action,
            @Size(max = 600) String rowKey,
            @Size(max = 4) List<@Size(max = 600) String> extraKeys,
            PriceMatcher.PriceBasis basis,
            @DecimalMin(value = "0.001") @DecimalMax("9999999") @Digits(integer = 7, fraction = 3) BigDecimal price) {}

    /** What the devis would charge on each reading of the printed price, to choose from. */
    public record BasisOption(PriceMatcher.PriceBasis basis, String price) {}

    public record RowView(String key, String name, String priceText, int page, String packaging, Integer carton,
                          String listName) {}

    public record Item(UUID productId, String name, String slug, String categoryId, boolean active,
                       Integer packQuantity, String unitLabel, PriceLinkState state, RowView row, RowView proposal,
                       PriceMatcher.Source proposalSource, BigDecimal manualPrice, String price, String note,
                       Instant checkedAt, List<RowView> extraRows, PriceMatcher.PriceBasis basis, int soldPieces,
                       BigDecimal soldPrice, BigDecimal catalogPrice, boolean priceGap, List<BasisOption> options) {}

    public record Counts(int total, int checked, int pending, int sureProposals) {}

    /**
     * One checked product, portable from one database to another (a computer's
     * to the live site's): the product by its catalogue id, the PDF lines by
     * their keys, which the same PDF gives everywhere.
     */
    public record LinkExport(
            @NotNull @Size(max = 120) String sourceId,
            @Size(max = 200) String slug,
            @Size(max = 300) String name,
            @NotNull PriceLinkState state,
            @Size(max = 5) List<@Size(max = 600) String> rowKeys,
            PriceMatcher.PriceBasis basis,
            @DecimalMin(value = "0.001") @Digits(integer = 7, fraction = 3) BigDecimal manualPrice) {}

    public record ImportResult(int imported, List<String> unknownProducts, List<String> missingLines) {}

    public record Job(boolean running, int done, int total, Instant finishedAt) {}

    public record Overview(List<Item> items, Counts counts, Job job, int priceRows, boolean aiConfigured) {}

    private final ProductPriceLinkRepository links;
    private final ProductRepository products;
    private final PriceMatcher matcher;
    private final QuoteAgentSettingsRepository agentSettings;
    private final QuoteAgentEnvironment env;
    private final TransactionTemplate tx;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "price-links");
        thread.setDaemon(true);
        return thread;
    });

    private volatile boolean running;
    private volatile int done;
    private volatile int total;
    private volatile Instant finishedAt;

    public PriceLinkService(ProductPriceLinkRepository links, ProductRepository products, PriceMatcher matcher,
                            QuoteAgentSettingsRepository agentSettings, QuoteAgentEnvironment env,
                            PlatformTransactionManager transactions) {
        this.links = links;
        this.products = products;
        this.matcher = matcher;
        this.agentSettings = agentSettings;
        this.env = env;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    // ------------------------------------------------------------ reading

    public Overview overview() {
        Map<String, PriceListRow> rows = matcher.currentRowsByKey();
        Map<UUID, ProductPriceLink> byProduct = new HashMap<>();
        links.findAll().forEach(link -> byProduct.put(link.getProductId(), link));
        List<Item> items = tx.execute(s -> products.findAll().stream()
                .filter(Product::isActive)
                .map(product -> item(product, byProduct.get(product.getId()), rows))
                .sorted(Comparator.comparing((Item i) -> i.state() != PriceLinkState.PENDING)
                        .thenComparing(Item::categoryId, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Item::name))
                .toList());
        int checked = (int) items.stream().filter(i -> i.state() != PriceLinkState.PENDING).count();
        int sure = (int) items.stream().filter(i -> i.state() == PriceLinkState.PENDING
                && i.proposalSource() == PriceMatcher.Source.SURE && i.proposal() != null).count();
        return new Overview(items, new Counts(items.size(), checked, items.size() - checked, sure),
                new Job(running, done, total, finishedAt), rows.size(), matcher.aiConfigured());
    }

    public List<RowView> searchRows(String query) {
        List<PriceListRow> all = matcher.currentRows();
        List<PriceListRow> found = query == null || query.isBlank() ? all.stream().limit(30).toList()
                : matcher.search(all, query, 25);
        return found.stream().map(PriceLinkService::view).toList();
    }

    // ------------------------------------------------------------ deciding

    public Item decide(UUID productId, DecisionRequest request, String by) {
        return tx.execute(s -> {
            Product product = products.findById(productId).orElseThrow(() ->
                    new ApiException(HttpStatus.NOT_FOUND, "product_not_found", "Produit introuvable."));
            ProductPriceLink link = links.findById(productId).orElseGet(() -> new ProductPriceLink(productId));
            Map<String, PriceListRow> rows = matcher.currentRowsByKey();
            switch (request.action()) {
                case CONFIRM_ROW -> {
                    List<String> keys = new ArrayList<>();
                    if (request.rowKey() != null) keys.add(request.rowKey());
                    if (request.extraKeys() != null) request.extraKeys().stream().filter(k -> !keys.contains(k)).forEach(keys::add);
                    List<PriceListRow> chosen = new ArrayList<>();
                    for (String key : keys) {
                        PriceListRow row = rows.get(key);
                        if (row == null) {
                            throw new ApiException(HttpStatus.BAD_REQUEST, "row_unknown",
                                    "Cette ligne n'est plus dans la liste de prix : rechargez la page.");
                        }
                        chosen.add(row);
                    }
                    if (chosen.isEmpty()) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "row_required", "Choisissez une ligne du PDF.");
                    }
                    PriceMatcher.PriceBasis basis = request.basis() != null && PriceMatcher.applicable(request.basis(), chosen)
                            ? request.basis()
                            : PriceMatcher.bestBasis(chosen, PriceMatcher.soldPieces(product), PriceMatcher.catalogPrice(product));
                    link.confirmRows(keys, PriceMatcher.describe(chosen.get(0)), basis, by);
                }
                case MANUAL -> {
                    if (request.price() == null) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "price_required", "Saisissez le prix HT.");
                    }
                    link.setManual(request.price().setScale(3, RoundingMode.HALF_UP), by);
                }
                case ON_REQUEST -> link.setOnRequest(by);
                case RESET -> link.reopen(null);
            }
            links.save(link);
            return item(product, link, rows);
        });
    }

    /** Every checked product, to carry the checks to another database. */
    public List<LinkExport> export() {
        Map<String, PriceListRow> rows = matcher.currentRowsByKey();
        return tx.execute(s -> {
            List<LinkExport> out = new ArrayList<>();
            for (ProductPriceLink link : links.findAll()) {
                if (link.getState() == PriceLinkState.PENDING) continue;
                Product product = products.findById(link.getProductId()).orElse(null);
                if (product == null || product.getSourceId() == null) continue;
                PriceMatcher.PriceBasis basis = link.getPriceBasis();
                if (link.getState() == PriceLinkState.CONFIRMED && basis == null) {
                    List<PriceListRow> found = link.getRowKeys().stream().map(rows::get).filter(java.util.Objects::nonNull).toList();
                    if (!found.isEmpty()) {
                        basis = PriceMatcher.bestBasis(found, PriceMatcher.soldPieces(product), PriceMatcher.catalogPrice(product));
                    }
                }
                out.add(new LinkExport(product.getSourceId(), product.getSlug(), product.getNameFr(), link.getState(),
                        link.getState() == PriceLinkState.CONFIRMED ? link.getRowKeys() : List.of(), basis,
                        link.getManualPrice()));
            }
            return out;
        });
    }

    /**
     * Checks carried from another database. A product is found by its catalogue
     * id (then its slug), a PDF line by its key; what cannot be found is listed
     * and left "à vérifier", never guessed.
     */
    public ImportResult importLinks(List<LinkExport> entries, String by) {
        List<String> unknown = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        Integer imported = tx.execute(s -> {
            Map<String, PriceListRow> rows = matcher.currentRowsByKey();
            int count = 0;
            for (LinkExport entry : entries) {
                Product product = products.findBySourceId(entry.sourceId())
                        .or(() -> entry.slug() == null ? java.util.Optional.empty() : products.findBySlug(entry.slug()))
                        .orElse(null);
                if (product == null) {
                    unknown.add(entry.name() != null ? entry.name() : entry.sourceId());
                    continue;
                }
                ProductPriceLink link = links.findById(product.getId()).orElseGet(() -> new ProductPriceLink(product.getId()));
                switch (entry.state()) {
                    case CONFIRMED -> {
                        List<String> keys = entry.rowKeys() == null ? List.of() : entry.rowKeys();
                        List<PriceListRow> found = keys.stream().map(rows::get).filter(java.util.Objects::nonNull).toList();
                        if (keys.isEmpty() || found.size() != keys.size()) {
                            missing.add(product.getNameFr());
                            continue;
                        }
                        PriceMatcher.PriceBasis basis = entry.basis() != null && PriceMatcher.applicable(entry.basis(), found)
                                ? entry.basis()
                                : PriceMatcher.bestBasis(found, PriceMatcher.soldPieces(product), PriceMatcher.catalogPrice(product));
                        link.confirmRows(keys, PriceMatcher.describe(found.get(0)), basis, by);
                    }
                    case MANUAL -> {
                        if (entry.manualPrice() == null) {
                            missing.add(product.getNameFr());
                            continue;
                        }
                        link.setManual(entry.manualPrice().setScale(3, RoundingMode.HALF_UP), by);
                    }
                    case ON_REQUEST -> link.setOnRequest(by);
                    default -> {
                        continue;
                    }
                }
                links.save(link);
                count++;
            }
            return count;
        });
        return new ImportResult(imported == null ? 0 : imported, unknown, missing);
    }

    /** Confirms every pairing the agent found sure (the same words and size), in one go. */
    public int confirmSure(String by) {
        Integer count = tx.execute(s -> {
            Map<String, PriceListRow> rows = matcher.currentRowsByKey();
            int confirmed = 0;
            for (ProductPriceLink link : links.findByState(PriceLinkState.PENDING)) {
                if (link.getProposalSource() != PriceMatcher.Source.SURE || link.getProposalKey() == null) continue;
                PriceListRow row = rows.get(link.getProposalKey());
                Product product = products.findById(link.getProductId()).orElse(null);
                if (row == null || product == null || !product.isActive()) continue;
                PriceMatcher.PriceBasis basis = link.getProposalBasis() != null ? link.getProposalBasis()
                        : PriceMatcher.bestBasis(List.of(row), PriceMatcher.soldPieces(product), PriceMatcher.catalogPrice(product));
                link.confirmRows(List.of(PriceMatcher.key(row)), PriceMatcher.describe(row), basis, by);
                links.save(link);
                confirmed++;
            }
            return confirmed;
        });
        return count == null ? 0 : count;
    }

    // ------------------------------------------------------------ proposing

    /** Proposes a line for every product still to check, in the background. */
    /** Which products to propose again: never looked at, also those with nothing found, or every unchecked one. */
    public enum Scope { NEW, MISSING, ALL }

    public Job propose(Scope scope) {
        synchronized (this) {
            if (running) return new Job(true, done, total, finishedAt);
            running = true;
            done = 0;
            total = 0;
        }
        if (env.async()) worker.submit(() -> run(scope));
        else run(scope);
        return new Job(running, done, total, finishedAt);
    }

    private record Input(UUID productId, String name, String format, String supplierReference, Integer pack,
                         int soldPieces, BigDecimal catalogPrice) {}

    private void run(Scope scope) {
        try {
            List<PriceListRow> rows = matcher.currentRows();
            if (rows.isEmpty()) return;
            Set<String> neutral = matcher.neutralWords();
            String model = model();
            List<Input> inputs = tx.execute(s -> {
                Map<UUID, ProductPriceLink> byProduct = new HashMap<>();
                links.findAll().forEach(link -> byProduct.put(link.getProductId(), link));
                List<Input> list = new ArrayList<>();
                for (Product product : products.findAll()) {
                    if (!product.isActive()) continue;
                    ProductPriceLink link = byProduct.get(product.getId());
                    if (link != null && link.getState() != PriceLinkState.PENDING) continue;
                    boolean proposed = link != null && link.getProposedAt() != null;
                    if (scope == Scope.NEW && proposed) continue;
                    if (scope == Scope.MISSING && proposed && link.getProposalSource() != PriceMatcher.Source.NONE) continue;
                    String format = product.getFormats().isEmpty() ? null : product.getFormats().get(0).getFormatValue();
                    list.add(new Input(product.getId(), product.getNameFr(), format, product.getSupplierReference(),
                            product.isPackOnly() ? product.getPackQuantity() : null,
                            PriceMatcher.soldPieces(product), PriceMatcher.catalogPrice(product)));
                }
                return list;
            });
            total = inputs.size();
            for (Input input : inputs) {
                PriceMatcher.Suggestion suggestion = matcher.suggest(input.name(), input.format(),
                        input.supplierReference(), input.pack(), rows, neutral, model, true);
                tx.executeWithoutResult(s -> {
                    ProductPriceLink link = links.findById(input.productId())
                            .orElseGet(() -> new ProductPriceLink(input.productId()));
                    if (link.getState() != PriceLinkState.PENDING) return;
                    link.propose(suggestion.row() == null ? null : PriceMatcher.key(suggestion.row()), suggestion.source());
                    link.setProposalBasis(suggestion.row() == null ? null
                            : PriceMatcher.bestBasis(List.of(suggestion.row()), input.soldPieces(), input.catalogPrice()));
                    links.save(link);
                });
                done++;
                if (suggestion.source() != PriceMatcher.Source.SURE && matcher.aiConfigured() && env.async()) {
                    Thread.sleep(AI_PAUSE_MS);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException error) {
            log.warn("Price pairing proposals stopped: {}", error.getMessage());
        } finally {
            running = false;
            finishedAt = Instant.now();
        }
    }

    /**
     * A new or removed price list: a confirmed pairing whose line is gone goes
     * back to "à vérifier" (a line still there keeps its pairing and takes
     * its new price), then the agent proposes again.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPriceListsChanged(PriceListsChangedEvent event) {
        tx.executeWithoutResult(s -> {
            Map<String, PriceListRow> rows = matcher.currentRowsByKey();
            for (ProductPriceLink link : links.findByState(PriceLinkState.CONFIRMED)) {
                if (!rows.keySet().containsAll(link.getRowKeys())) {
                    link.reopen("Sa ligne n'est plus dans la liste de prix (" + link.getRowLabel() + ").");
                    links.save(link);
                }
            }
        });
        propose(Scope.NEW);
    }

    /** After a restart, products never looked at (new ones, a first start) get their proposal. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (env.async()) propose(Scope.NEW);
    }

    // ------------------------------------------------------------ helpers

    private Item item(Product product, ProductPriceLink link, Map<String, PriceListRow> rows) {
        boolean byLots = product.isPackOnly() && product.getPackQuantity() != null;
        int soldPieces = PriceMatcher.soldPieces(product);
        BigDecimal catalog = PriceMatcher.catalogPrice(product);
        PriceLinkState state = link == null ? PriceLinkState.PENDING : link.getState();
        String note = link == null ? null : link.getNote();

        List<PriceListRow> confirmed = new ArrayList<>();
        if (state == PriceLinkState.CONFIRMED) {
            for (String key : link.getRowKeys()) {
                PriceListRow row = rows.get(key);
                if (row == null) {
                    confirmed.clear();
                    break;
                }
                confirmed.add(row);
            }
            if (confirmed.isEmpty()) {
                state = PriceLinkState.PENDING;
                note = "Sa ligne n'est plus dans la liste de prix.";
            }
        }
        PriceListRow proposal = link == null || link.getProposalKey() == null ? null : rows.get(link.getProposalKey());

        List<PriceListRow> shown = state == PriceLinkState.CONFIRMED ? confirmed
                : state == PriceLinkState.PENDING && proposal != null ? List.of(proposal) : List.of();
        PriceMatcher.PriceBasis basis = null;
        BigDecimal sold = null;
        List<BasisOption> options = new ArrayList<>();
        if (!shown.isEmpty()) {
            PriceMatcher.PriceBasis chosen = state == PriceLinkState.CONFIRMED ? link.getPriceBasis()
                    : link.getProposalBasis();
            basis = chosen != null ? chosen : PriceMatcher.bestBasis(shown, soldPieces, catalog);
            sold = PriceMatcher.soldUnitPrice(shown, basis, soldPieces);
            for (PriceMatcher.PriceBasis option : PriceMatcher.PriceBasis.values()) {
                if (PriceMatcher.applicable(option, shown)) {
                    options.add(new BasisOption(option, soldText(PriceMatcher.soldUnitPrice(shown, option, soldPieces),
                            soldPieces, byLots)));
                }
            }
        } else if (state == PriceLinkState.MANUAL) {
            sold = link.getManualPrice().multiply(BigDecimal.valueOf(soldPieces)).setScale(3, RoundingMode.HALF_UP);
        }
        String price = state == PriceLinkState.ON_REQUEST ? "Sur demande" : sold == null ? null : soldText(sold, soldPieces, byLots);
        boolean gap = sold != null && catalog != null && catalog.signum() > 0
                && Math.abs(Math.log(sold.doubleValue() / catalog.doubleValue())) > Math.log(1.5);
        return new Item(product.getId(), product.getNameFr(), product.getSlug(), product.getCategoryId(), product.isActive(),
                byLots ? product.getPackQuantity() : null, product.getUnitLabel(), state,
                state == PriceLinkState.CONFIRMED ? view(confirmed.get(0)) : null,
                proposal == null ? null : view(proposal),
                link == null ? null : link.getProposalSource(),
                link == null ? null : link.getManualPrice(), price, note,
                link == null ? null : link.getCheckedAt(),
                state == PriceLinkState.CONFIRMED ? confirmed.subList(1, confirmed.size()).stream().map(PriceLinkService::view).toList() : List.of(),
                basis, soldPieces, sold, catalog, gap, options);
    }

    /** "83,616 TND HT le lot de 6 (13,936 la pièce)", exactly what a devis will charge. */
    private static String soldText(BigDecimal sold, int soldPieces, boolean byLots) {
        if (soldPieces <= 1) return money(sold) + " TND HT l'unité";
        BigDecimal piece = sold.divide(BigDecimal.valueOf(soldPieces), 3, RoundingMode.HALF_UP);
        return money(sold) + " TND HT " + (byLots ? "le lot de " : "les ") + soldPieces + " (" + money(piece) + " la pièce)";
    }

    private static RowView view(PriceListRow row) {
        return row == null ? null : new RowView(PriceMatcher.key(row), row.getName(), row.getPriceText(), row.getPage(),
                row.getPackaging(), row.getCartonQuantity(), row.getListName());
    }

    private String model() {
        return agentSettings.findById(QuoteAgentSettings.SINGLETON)
                .map(QuoteAgentSettings::getModel)
                .filter(model -> model != null && !model.isBlank())
                .orElse(env.model());
    }

    private static String money(BigDecimal amount) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols();
        symbols.setDecimalSeparator(',');
        symbols.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0.000", symbols).format(amount.setScale(3, RoundingMode.HALF_UP));
    }
}
