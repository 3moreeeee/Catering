import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { IDENTITY_API_URL } from '../auth/identity-api.token';
import { Quote, QuoteDraftStatus, QuoteStatus } from '../cart/cart.models';
import { LocalizedText } from '../../shared/models/localized-text.model';

/**
 * Wire types for the back office.
 *
 * `AdminProduct` is the API's own shape, not the storefront `Product`: the back
 * office edits the database record (UUID, sourceId, active flag, price), which
 * the bundled storefront model deliberately does not carry.
 */
export interface AdminProductImage {
  readonly src: string;
  readonly alt: LocalizedText | null;
  readonly width: number | null;
  readonly height: number | null;
}

export interface AdminProductFormat {
  readonly id: string | null;
  readonly value: string;
  readonly packQuantity: number | null;
  readonly sizeBucket: string | null;
  readonly reference: string | null;
}

export interface AdminProduct {
  readonly id: string;
  readonly sourceId: string;
  readonly slug: string;
  readonly name: LocalizedText;
  readonly shortDescription: LocalizedText | null;
  readonly description: LocalizedText | null;
  readonly categoryId: string;
  readonly subcategoryId: string | null;
  readonly brandId: string | null;
  readonly industries: readonly string[];
  readonly price: number | null;
  readonly currency: string | null;
  readonly offerPrice: number | null;
  readonly offerStartsAt: string | null;
  readonly offerEndsAt: string | null;
  readonly offerActive: boolean;
  readonly offerCurrentlyActive: boolean;
  readonly stockQuantity: number | null;
  readonly reference: string | null;
  readonly technicalSheetUrl: string | null;
  readonly featured: boolean;
  readonly active: boolean;
  readonly needsVerification: boolean;
  readonly seoTitle: LocalizedText | null;
  readonly seoDescription: LocalizedText | null;
  readonly images: readonly AdminProductImage[];
  readonly formats: readonly AdminProductFormat[];
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly saleMode: 'UNIT' | 'PACK_ONLY';
  /** Price of one piece; null unless PACK_ONLY. */
  readonly unitPrice: number | null;
  /** Pieces per pack, read from the primary format. */
  readonly packQuantity: number | null;
  readonly unitLabel: string | null;
  /** unitPrice × packQuantity, computed by the server; null unless PACK_ONLY. */
  readonly packPrice: number | null;
}

/** Mirrors the backend ProductRequest record field for field. */
export interface ProductPayload {
  readonly sourceId: string;
  readonly slug: string;
  readonly nameFr: string;
  readonly nameEn: string | null;
  readonly shortDescriptionFr: string | null;
  readonly shortDescriptionEn: string | null;
  readonly descriptionFr: string | null;
  readonly descriptionEn: string | null;
  readonly categoryId: string;
  readonly subcategoryId: string | null;
  readonly brandId: string | null;
  readonly industries: readonly string[];
  readonly price: number | null;
  readonly currency: string | null;
  readonly stockQuantity: number | null;
  readonly reference: string | null;
  readonly technicalSheetUrl: string | null;
  readonly featured: boolean;
  readonly needsVerification: boolean;
  readonly seoTitleFr: string | null;
  readonly seoTitleEn: string | null;
  readonly seoDescriptionFr: string | null;
  readonly seoDescriptionEn: string | null;
  readonly images: readonly {
    src: string;
    altFr: string;
    altEn: string | null;
    width: number | null;
    height: number | null;
  }[];
  readonly formats: readonly {
    id: string | null;
    value: string;
    packQuantity: number | null;
    sizeBucket: string | null;
    reference: string | null;
  }[];
  readonly saleMode: 'UNIT' | 'PACK_ONLY';
  /** Required for PACK_ONLY; the server derives the pack price and ignores `price`. */
  readonly unitPrice: number | null;
  /** Written by the server onto the primary format. */
  readonly packQuantity: number | null;
  readonly unitLabel: string | null;
}

export interface AdminCategory {
  readonly id: string;
  readonly externalId: string;
  readonly slug: string;
  readonly name: LocalizedText;
  readonly subcategories: readonly AdminCategory[];
}

/**
 * A division's categories and their sub-categories as one list for a select,
 * each sub-category named "Verres et gobelets › Gobelets en PET".
 */
export function flattenSubcategories(
  division: AdminCategory | undefined,
): readonly AdminCategory[] {
  return (division?.subcategories ?? []).flatMap((category) => [
    category,
    ...category.subcategories.map((sub) => ({
      ...sub,
      name: {
        fr: `${category.name.fr} › ${sub.name.fr}`,
        en: `${category.name.en} › ${sub.name.en}`,
      },
    })),
  ]);
}

export interface AdminBrand {
  readonly id: string;
  readonly externalId: string;
  readonly name: string;
}

/** Active products in one division, for the catalogue chart. */
export interface CategoryCount {
  readonly categoryId: string;
  readonly name: LocalizedText;
  readonly products: number;
}

/** One day of quote activity. Silent days are present with a zero. */
export interface DayCount {
  readonly day: string;
  readonly quotes: number;
}

export interface DashboardStats {
  readonly clients: number;
  readonly administrators: number;
  readonly activeProducts: number;
  readonly inactiveProducts: number;
  readonly pricedProducts: number;
  readonly unpricedActiveProducts: number;
  readonly configuredOffers: number;
  readonly quotesSubmitted: number;
  readonly quotesInReview: number;
  readonly quotesAnswered: number;
  readonly quotesClosed: number;
  readonly recentQuotes: readonly Quote[];
  readonly catalogueByCategory: readonly CategoryCount[];
  readonly quotesByDay: readonly DayCount[];
}

/** The quote agent's parameters, edited in "Agent devis". */
export interface QuoteAgentSettings {
  readonly enabled: boolean;
  readonly notifyEmails: string | null;
  readonly senderName: string | null;
  readonly replyTo: string | null;
  readonly signature: string | null;
  readonly instructions: string | null;
  readonly validityDays: number;
  readonly vatRate: number;
  readonly model: string | null;
  readonly updatedAt?: string | null;
}

/** What is wired on the server; secrets are only reported as present or not. */
export interface QuoteAgentStatus {
  readonly aiConfigured: boolean;
  readonly model: string;
  readonly mailTransport: 'gmail' | 'smtp' | 'brevo' | 'log';
  readonly mailDelivers: boolean;
  readonly mailFrom: string | null;
  readonly priceListRows: number;
}

/** The Telegram bot that alerts the administrators, and the phones linked to it. */
export interface TelegramStatus {
  readonly configured: boolean;
  readonly botUsername: string | null;
  readonly mode: 'webhook' | 'polling';
  readonly chats: readonly { readonly chatId: number; readonly name: string; readonly linkedAt: string }[];
}

export interface TelegramLinkCode {
  readonly code: string;
  readonly url: string;
  readonly expiresAt: string;
}

/** A line of the price-list PDF. */
export interface PriceRow {
  readonly key: string;
  readonly name: string;
  readonly priceText: string;
  readonly page: number;
  readonly packaging: string | null;
  readonly carton: number | null;
  readonly listName: string;
}

export type PriceLinkState = 'PENDING' | 'CONFIRMED' | 'MANUAL' | 'ON_REQUEST';

/** How one product is priced in a devis, as checked in "Prix des produits". */
export interface PriceLinkItem {
  readonly productId: string;
  readonly name: string;
  readonly slug: string;
  readonly categoryId: string | null;
  readonly active: boolean;
  readonly packQuantity: number | null;
  readonly unitLabel: string | null;
  readonly state: PriceLinkState;
  readonly row: PriceRow | null;
  readonly proposal: PriceRow | null;
  readonly proposalSource: 'SURE' | 'AI' | 'NONE' | null;
  readonly manualPrice: number | null;
  /** Exactly what a devis will use, in words. */
  readonly price: string | null;
  readonly note: string | null;
  readonly checkedAt: string | null;
  /** Further lines priced with the first (a lid sold with its cup). */
  readonly extraRows: readonly PriceRow[];
  /** What the PDF price is for: one piece, the PDF's packet, or what the site sells. */
  readonly basis: PriceBasis | null;
  readonly soldPieces: number;
  readonly soldPrice: number | null;
  /** The site's current price, a guide: a big gap usually means a wrong line or basis. */
  readonly catalogPrice: number | null;
  readonly priceGap: boolean;
  readonly options: readonly { readonly basis: PriceBasis; readonly price: string }[];
}

export type PriceBasis = 'PIECE' | 'PACKET' | 'SOLD_UNIT';

export interface PriceLinksOverview {
  readonly items: readonly PriceLinkItem[];
  readonly counts: { readonly total: number; readonly checked: number; readonly pending: number; readonly sureProposals: number };
  readonly job: { readonly running: boolean; readonly done: number; readonly total: number; readonly finishedAt: string | null };
  readonly priceRows: number;
  readonly aiConfigured: boolean;
}

export type PriceLinkDecision =
  | {
      readonly action: 'CONFIRM_ROW';
      readonly rowKey: string;
      readonly extraKeys?: readonly string[];
      readonly basis?: PriceBasis | null;
    }
  | { readonly action: 'MANUAL'; readonly price: number }
  | { readonly action: 'ON_REQUEST' }
  | { readonly action: 'RESET' };

/** A mailbox the agent can send from; the password never comes back. */
export interface MailAccount {
  readonly id: string;
  readonly email: string;
  readonly host: string;
  readonly port: number;
  readonly active: boolean;
  readonly passwordReadable: boolean;
  readonly lastTestAt: string | null;
  readonly lastTestOk: boolean | null;
  readonly lastTestError: string | null;
}

/** An empty password on an update keeps the stored one. */
export interface MailAccountRequest {
  readonly email: string;
  readonly password: string | null;
  readonly host: string | null;
  readonly port: number | null;
}

/** The e-mail the agent wrote for one demande de devis. */
export interface QuoteDraft {
  readonly quoteId: string;
  readonly reference: string;
  readonly status: QuoteDraftStatus;
  readonly subject: string | null;
  readonly body: string | null;
  readonly error: string | null;
  readonly generatedAt: string | null;
  readonly sentAt: string | null;
  readonly sentTo: string | null;
  /** The devis PDF attached to the e-mail, once generated. */
  readonly pdfFile: string | null;
  readonly pdfGeneratedAt: string | null;
}

/** One line of the devis, as the administrator can correct it. */
export interface DevisLine {
  readonly id: string;
  readonly name: string;
  readonly formatValue: string | null;
  readonly quantity: number;
  readonly packQuantity: number | null;
  readonly unitLabel: string | null;
  /** The price of what is sold: one piece, or one lot on a lot line. */
  readonly unitPrice: number | null;
  readonly lineTotal: number | null;
  readonly priceSource: string | null;
}

export interface Devis {
  readonly quoteId: string;
  readonly reference: string;
  readonly lines: readonly DevisLine[];
  readonly vatRate: number;
  readonly validityDays: number;
  readonly notes: string | null;
  readonly totalHt: number;
  readonly vat: number;
  readonly totalTtc: number;
  readonly hasUnpricedLines: boolean;
  readonly pdfFile: string | null;
  readonly pdfGeneratedAt: string | null;
  readonly sent: boolean;
  /** Before the discount; totalHt is what remains after it. */
  readonly grossHt?: number;
  readonly discountRate?: number;
  readonly discount?: number;
}

export interface DevisRequest {
  readonly lines: readonly {
    readonly id: string;
    readonly name: string;
    readonly quantity: number;
    readonly unitPrice: number | null;
  }[];
  readonly vatRate: number;
  readonly validityDays: number;
  readonly notes: string | null;
  /** False only brings the PDF up to date and leaves the e-mail as it is. */
  readonly rewriteEmail?: boolean;
  /** A discount on the whole devis, in %, for a faithful client. */
  readonly discountRate?: number;
}

export interface Page<T> {
  readonly items: readonly T[];
  readonly total: number;
  readonly page: number;
  readonly pageSize: number;
  readonly totalPages: number;
}

export interface AdminProductQuery {
  readonly q?: string;
  readonly category?: string;
  readonly status?: '' | 'active' | 'inactive';
  readonly priced?: '' | 'yes' | 'no';
  readonly page?: number;
  readonly pageSize?: number;
}

export interface OfferPayload {
  readonly offerPrice: number;
  readonly startsAt: string | null;
  readonly endsAt: string | null;
  readonly active: boolean;
}

export interface UploadedMedia {
  readonly url: string;
  readonly width: number | null;
  readonly height: number | null;
}

export type ImportStatus = 'QUEUED' | 'PROCESSING' | 'READY' | 'FAILED' | 'PUBLISHED' | 'DISCARDED';
export type ImportAction = 'CREATE' | 'REPLACE_IMAGE';

/** One photograph in the AI importer and the product the model proposed for it. */
export interface ImportItem {
  readonly id: string;
  readonly status: ImportStatus;
  readonly action: ImportAction | null;
  readonly originalFilename: string;
  readonly imageUrl: string;
  readonly displayUrl: string;
  readonly imageWidth: number | null;
  readonly imageHeight: number | null;
  readonly nameFr: string | null;
  readonly nameEn: string | null;
  readonly shortDescriptionFr: string | null;
  readonly shortDescriptionEn: string | null;
  readonly descriptionFr: string | null;
  readonly descriptionEn: string | null;
  readonly categoryId: string | null;
  readonly subcategoryId: string | null;
  readonly brandId: string | null;
  readonly industries: readonly string[];
  readonly formatValue: string | null;
  readonly packQuantity: number | null;
  readonly unitLabel: string | null;
  readonly matchedProductId: string | null;
  readonly matchedProductName: string | null;
  readonly matchScore: number | null;
  readonly publishedProductId: string | null;
  readonly model: string | null;
  readonly error: string | null;
  /** Set when the file name contradicts the label the model read on the photo. */
  readonly warning: string | null;
  /** The price-list row the price was taken from ("Liste des Couverts — FOURCHETTE EN BOIS — 0,090 …"). */
  readonly priceSource: string | null;
  /** How the price was derived, or why none was found. */
  readonly priceNote: string | null;
  readonly suggestedSaleMode: 'UNIT' | 'PACK_ONLY' | null;
  /** Unit price for PACK_ONLY, price of one lot for UNIT; copied from the price list. */
  readonly suggestedPrice: number | null;
  readonly attempts: number;
  readonly createdAt: string;
}

/** One loaded company price list. */
export interface PriceList {
  readonly listName: string;
  readonly sourceFile: string;
  readonly rows: number;
  readonly uploadedAt: string;
}

export interface ImportList {
  readonly configured: boolean;
  readonly model: string | null;
  readonly counts: Readonly<Record<ImportStatus, number>>;
  readonly items: readonly ImportItem[];
}

/** Mirrors ProductImportDtos.UpdateRequest field for field. */
export interface ImportUpdatePayload {
  readonly action: ImportAction;
  readonly matchedProductId: string | null;
  readonly nameFr: string;
  readonly nameEn: string | null;
  readonly shortDescriptionFr: string | null;
  readonly shortDescriptionEn: string | null;
  readonly descriptionFr: string | null;
  readonly descriptionEn: string | null;
  readonly categoryId: string;
  readonly subcategoryId: string | null;
  readonly brandId: string | null;
  readonly industries: readonly string[];
  readonly formatValue: string | null;
  readonly packQuantity: number | null;
  readonly unitLabel: string | null;
}

/** The price is typed by the administrator; the model never proposes one. */
export interface ImportPublishPayload {
  /** Null keeps an existing product's price when only its photo is replaced. */
  readonly saleMode: 'UNIT' | 'PACK_ONLY' | null;
  readonly price: number | null;
  readonly unitPrice: number | null;
}

@Injectable({ providedIn: 'root' })
export class AdminApiService {
  private readonly http = inject(HttpClient);
  private readonly apiUrl = inject(IDENTITY_API_URL);
  private readonly options = { withCredentials: true } as const;

  stats(): Promise<DashboardStats> {
    return firstValueFrom(
      this.http.get<DashboardStats>(`${this.apiUrl}/admin/stats`, this.options),
    );
  }

  products(query: AdminProductQuery): Promise<Page<AdminProduct>> {
    let params = new HttpParams();
    for (const [key, value] of Object.entries(query)) {
      if (value !== undefined && value !== null && value !== '')
        params = params.set(key, String(value));
    }
    return firstValueFrom(
      this.http.get<Page<AdminProduct>>(`${this.apiUrl}/admin/products`, {
        ...this.options,
        params,
      }),
    );
  }

  product(id: string): Promise<AdminProduct> {
    return firstValueFrom(
      this.http.get<AdminProduct>(`${this.apiUrl}/products/id/${id}`, this.options),
    );
  }

  createProduct(payload: ProductPayload): Promise<AdminProduct> {
    return firstValueFrom(
      this.http.post<AdminProduct>(`${this.apiUrl}/products`, payload, this.options),
    );
  }

  updateProduct(id: string, payload: ProductPayload): Promise<AdminProduct> {
    return firstValueFrom(
      this.http.put<AdminProduct>(`${this.apiUrl}/products/${id}`, payload, this.options),
    );
  }

  /** A null price returns the reference to "prix sur demande". */
  updatePrice(
    id: string,
    price: number | null,
    stockQuantity?: number | null,
  ): Promise<AdminProduct> {
    return firstValueFrom(
      this.http.patch<AdminProduct>(
        `${this.apiUrl}/products/${id}/price`,
        { price, currency: price === null ? null : 'TND', stockQuantity: stockQuantity ?? null },
        this.options,
      ),
    );
  }

  deactivateProduct(id: string): Promise<void> {
    return firstValueFrom(this.http.delete<void>(`${this.apiUrl}/products/${id}`, this.options));
  }

  reactivateProduct(id: string): Promise<AdminProduct> {
    return firstValueFrom(
      this.http.post<AdminProduct>(`${this.apiUrl}/products/${id}/reactivate`, {}, this.options),
    );
  }

  offers(q = '', page = 0, pageSize = 25): Promise<Page<AdminProduct>> {
    let params = new HttpParams().set('page', page).set('pageSize', pageSize);
    if (q) params = params.set('q', q);
    return firstValueFrom(
      this.http.get<Page<AdminProduct>>(`${this.apiUrl}/admin/offers`, { ...this.options, params }),
    );
  }

  saveOffer(productId: string, payload: OfferPayload): Promise<AdminProduct> {
    return firstValueFrom(
      this.http.put<AdminProduct>(
        `${this.apiUrl}/admin/offers/${productId}`,
        payload,
        this.options,
      ),
    );
  }

  deleteOffer(productId: string): Promise<void> {
    return firstValueFrom(
      this.http.delete<void>(`${this.apiUrl}/admin/offers/${productId}`, this.options),
    );
  }

  uploadProductImage(file: File): Promise<UploadedMedia> {
    const body = new FormData();
    body.append('file', file, file.name);
    return firstValueFrom(
      this.http.put<UploadedMedia>(`${this.apiUrl}/admin/media/product-image`, body, this.options),
    );
  }

  imports(status: 'ACTIVE' | 'ALL' | ImportStatus = 'ACTIVE'): Promise<ImportList> {
    return firstValueFrom(
      this.http.get<ImportList>(`${this.apiUrl}/admin/imports`, {
        ...this.options,
        params: new HttpParams().set('status', status),
      }),
    );
  }

  /** One file per request: the API caps a request at 11 MB. */
  uploadImport(file: File): Promise<readonly ImportItem[]> {
    const body = new FormData();
    body.append('files', file, file.name);
    return firstValueFrom(
      this.http.post<ImportItem[]>(`${this.apiUrl}/admin/imports`, body, this.options),
    );
  }

  updateImport(id: string, payload: ImportUpdatePayload): Promise<ImportItem> {
    return firstValueFrom(
      this.http.put<ImportItem>(`${this.apiUrl}/admin/imports/${id}`, payload, this.options),
    );
  }

  publishImport(id: string, payload: ImportPublishPayload): Promise<ImportItem> {
    return firstValueFrom(
      this.http.post<ImportItem>(
        `${this.apiUrl}/admin/imports/${id}/publish`,
        payload,
        this.options,
      ),
    );
  }

  retryImport(id: string): Promise<ImportItem> {
    return firstValueFrom(
      this.http.post<ImportItem>(`${this.apiUrl}/admin/imports/${id}/retry`, {}, this.options),
    );
  }

  priceLists(): Promise<readonly PriceList[]> {
    return firstValueFrom(
      this.http.get<PriceList[]>(`${this.apiUrl}/admin/imports/price-lists`, this.options),
    );
  }

  /** A list replaces the earlier edition of the same name. */
  uploadPriceList(file: File): Promise<readonly PriceList[]> {
    const body = new FormData();
    body.append('files', file, file.name);
    return firstValueFrom(
      this.http.post<PriceList[]>(`${this.apiUrl}/admin/imports/price-lists`, body, this.options),
    );
  }

  /** Its prices stop counting for the quote agent and the importer. */
  deletePriceList(listName: string): Promise<void> {
    return firstValueFrom(
      this.http.delete<void>(`${this.apiUrl}/admin/imports/price-lists`, {
        ...this.options,
        params: { listName },
      }),
    );
  }

  discardImport(id: string): Promise<void> {
    return firstValueFrom(
      this.http.delete<void>(`${this.apiUrl}/admin/imports/${id}`, this.options),
    );
  }

  categories(): Promise<readonly AdminCategory[]> {
    return firstValueFrom(this.http.get<AdminCategory[]>(`${this.apiUrl}/categories`));
  }

  brands(): Promise<readonly AdminBrand[]> {
    return firstValueFrom(this.http.get<AdminBrand[]>(`${this.apiUrl}/brands`));
  }

  agentSettings(): Promise<QuoteAgentSettings> {
    return firstValueFrom(
      this.http.get<QuoteAgentSettings>(`${this.apiUrl}/admin/quote-agent/settings`, this.options),
    );
  }

  saveAgentSettings(settings: QuoteAgentSettings): Promise<QuoteAgentSettings> {
    return firstValueFrom(
      this.http.put<QuoteAgentSettings>(
        `${this.apiUrl}/admin/quote-agent/settings`,
        settings,
        this.options,
      ),
    );
  }

  agentStatus(): Promise<QuoteAgentStatus> {
    return firstValueFrom(
      this.http.get<QuoteAgentStatus>(`${this.apiUrl}/admin/quote-agent/status`, this.options),
    );
  }

  sendTestEmail(to: string): Promise<void> {
    return firstValueFrom(
      this.http.post<void>(`${this.apiUrl}/admin/quote-agent/test-email`, { to }, this.options),
    );
  }

  priceLinks(): Promise<PriceLinksOverview> {
    return firstValueFrom(
      this.http.get<PriceLinksOverview>(`${this.apiUrl}/admin/price-links`, this.options),
    );
  }

  priceRows(query: string): Promise<readonly PriceRow[]> {
    return firstValueFrom(
      this.http.get<PriceRow[]>(`${this.apiUrl}/admin/price-links/rows`, {
        ...this.options,
        params: { q: query },
      }),
    );
  }

  decidePriceLink(productId: string, decision: PriceLinkDecision): Promise<PriceLinkItem> {
    return firstValueFrom(
      this.http.put<PriceLinkItem>(`${this.apiUrl}/admin/price-links/${productId}`, decision, this.options),
    );
  }

  confirmSurePriceLinks(): Promise<{ readonly confirmed: number }> {
    return firstValueFrom(
      this.http.post<{ confirmed: number }>(`${this.apiUrl}/admin/price-links/confirm-sure`, {}, this.options),
    );
  }

  /** MISSING: products never proposed or with nothing found; ALL: every unchecked product. */
  proposePriceLinks(scope: 'MISSING' | 'ALL'): Promise<void> {
    return firstValueFrom(
      this.http.post<void>(`${this.apiUrl}/admin/price-links/propose`, {}, {
        ...this.options,
        params: { scope },
      }),
    );
  }

  telegramStatus(): Promise<TelegramStatus> {
    return firstValueFrom(
      this.http.get<TelegramStatus>(`${this.apiUrl}/admin/quote-agent/telegram`, this.options),
    );
  }

  saveTelegramToken(token: string): Promise<TelegramStatus> {
    return firstValueFrom(
      this.http.put<TelegramStatus>(`${this.apiUrl}/admin/quote-agent/telegram`, { token }, this.options),
    );
  }

  removeTelegram(): Promise<void> {
    return firstValueFrom(
      this.http.delete<void>(`${this.apiUrl}/admin/quote-agent/telegram`, this.options),
    );
  }

  telegramLinkCode(): Promise<TelegramLinkCode> {
    return firstValueFrom(
      this.http.post<TelegramLinkCode>(`${this.apiUrl}/admin/quote-agent/telegram/link-code`, {}, this.options),
    );
  }

  unlinkTelegram(chatId: number): Promise<void> {
    return firstValueFrom(
      this.http.delete<void>(`${this.apiUrl}/admin/quote-agent/telegram/chats/${chatId}`, this.options),
    );
  }

  testTelegram(chatId: number): Promise<void> {
    return firstValueFrom(
      this.http.post<void>(`${this.apiUrl}/admin/quote-agent/telegram/chats/${chatId}/test`, {}, this.options),
    );
  }

  mailAccounts(): Promise<readonly MailAccount[]> {
    return firstValueFrom(
      this.http.get<MailAccount[]>(`${this.apiUrl}/admin/quote-agent/mail-accounts`, this.options),
    );
  }

  addMailAccount(request: MailAccountRequest): Promise<MailAccount> {
    return firstValueFrom(
      this.http.post<MailAccount>(`${this.apiUrl}/admin/quote-agent/mail-accounts`, request, this.options),
    );
  }

  updateMailAccount(id: string, request: MailAccountRequest): Promise<MailAccount> {
    return firstValueFrom(
      this.http.put<MailAccount>(
        `${this.apiUrl}/admin/quote-agent/mail-accounts/${id}`,
        request,
        this.options,
      ),
    );
  }

  deleteMailAccount(id: string): Promise<void> {
    return firstValueFrom(
      this.http.delete<void>(`${this.apiUrl}/admin/quote-agent/mail-accounts/${id}`, this.options),
    );
  }

  activateMailAccount(id: string): Promise<readonly MailAccount[]> {
    return firstValueFrom(
      this.http.post<MailAccount[]>(
        `${this.apiUrl}/admin/quote-agent/mail-accounts/${id}/activate`,
        {},
        this.options,
      ),
    );
  }

  testMailAccount(id: string, to: string): Promise<MailAccount> {
    return firstValueFrom(
      this.http.post<MailAccount>(
        `${this.apiUrl}/admin/quote-agent/mail-accounts/${id}/test`,
        { to },
        this.options,
      ),
    );
  }

  quoteDevis(quoteId: string): Promise<Devis> {
    return firstValueFrom(
      this.http.get<Devis>(`${this.apiUrl}/admin/quotes/${quoteId}/devis`, this.options),
    );
  }

  /** Saves the corrections, draws the PDF and rewrites the e-mail around it. */
  generateDevisPdf(quoteId: string, request: DevisRequest): Promise<Devis> {
    return firstValueFrom(
      this.http.post<Devis>(`${this.apiUrl}/admin/quotes/${quoteId}/devis/pdf`, request, this.options),
    );
  }

  devisPdf(quoteId: string): Promise<Blob> {
    return firstValueFrom(
      this.http.get(`${this.apiUrl}/admin/quotes/${quoteId}/devis/pdf`, {
        ...this.options,
        responseType: 'blob',
      }),
    );
  }

  quoteDraft(quoteId: string): Promise<QuoteDraft> {
    return firstValueFrom(
      this.http.get<QuoteDraft>(`${this.apiUrl}/admin/quotes/${quoteId}/draft`, this.options),
    );
  }

  saveQuoteDraft(quoteId: string, subject: string, body: string): Promise<QuoteDraft> {
    return firstValueFrom(
      this.http.put<QuoteDraft>(
        `${this.apiUrl}/admin/quotes/${quoteId}/draft`,
        { subject, body },
        this.options,
      ),
    );
  }

  regenerateQuoteDraft(quoteId: string): Promise<QuoteDraft> {
    return firstValueFrom(
      this.http.post<QuoteDraft>(
        `${this.apiUrl}/admin/quotes/${quoteId}/draft/regenerate`,
        {},
        this.options,
      ),
    );
  }

  /** The administrator's approval: the e-mail leaves for the client. */
  sendQuoteDraft(quoteId: string, subject: string, body: string): Promise<QuoteDraft> {
    return firstValueFrom(
      this.http.post<QuoteDraft>(
        `${this.apiUrl}/admin/quotes/${quoteId}/draft/send`,
        { subject, body },
        this.options,
      ),
    );
  }

  quotes(status: QuoteStatus | '', page = 0, pageSize = 25): Promise<Page<Quote>> {
    let params = new HttpParams().set('page', page).set('pageSize', pageSize);
    if (status) params = params.set('status', status);
    return firstValueFrom(
      this.http.get<Page<Quote>>(`${this.apiUrl}/quotes`, { ...this.options, params }),
    );
  }

  updateQuoteStatus(id: string, status: QuoteStatus, adminNote: string | null): Promise<Quote> {
    return firstValueFrom(
      this.http.patch<Quote>(
        `${this.apiUrl}/quotes/${id}/status`,
        { status, adminNote },
        this.options,
      ),
    );
  }

  /** Best-effort extraction of the API's machine-readable error code. */
  static errorCode(error: unknown): string {
    const body = (error as { error?: { code?: string } })?.error;
    return body?.code ?? 'unknown';
  }
}
