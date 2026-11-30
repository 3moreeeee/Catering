import { HttpClient } from '@angular/common/http';
import { isPlatformBrowser } from '@angular/common';
import {
  Injectable,
  PLATFORM_ID,
  afterNextRender,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AuthService } from '../auth/auth.service';
import { IDENTITY_API_URL } from '../auth/identity-api.token';
import { Product } from '../../shared/models/catalog.model';
import {
  Cart,
  CartItem,
  GuestQuotePayload,
  ProductPricePoint,
  Quote,
  QuoteSubmitPayload,
} from './cart.models';

const GUEST_KEY = 'fk.panier.v1';

/**
 * The panier.
 *
 * A signed-in buyer's panier lives on the server. A visitor without an account
 * keeps theirs in the browser: an account is optional, so anyone can gather
 * products and send them as a demande de devis with their contact details.
 * When that visitor signs in, the browser panier moves into their account and
 * the local copy is dropped.
 *
 * The browser copy holds what the page needs to show the lines (name, photo,
 * reference). Its prices are for display only: a guest request sends product
 * ids and quantities, and the server prices every line from the catalogue.
 *
 * The cart takes no payment. Submitting it creates either a direct order at the
 * displayed prices or a demande de devis (`kind`); the commercial team confirms
 * either one off-platform.
 */
@Injectable({ providedIn: 'root' })
export class CartService {
  private readonly http = inject(HttpClient);
  private readonly apiUrl = inject(IDENTITY_API_URL);
  private readonly auth = inject(AuthService);
  private readonly platformId = inject(PLATFORM_ID);

  private readonly serverCart = signal<Cart | null>(null);
  private readonly guestLines = signal<readonly CartItem[]>([]);

  /** True while the visitor builds the panier without an account. */
  readonly isGuest = computed(() => !this.auth.authenticated());
  readonly cart = computed<Cart | null>(() =>
    this.isGuest() ? guestCart(this.guestLines()) : this.serverCart(),
  );
  readonly loading = signal(false);
  readonly itemCount = computed(() => this.cart()?.itemCount ?? 0);
  readonly totalQuantity = computed(() => this.cart()?.totalQuantity ?? 0);
  readonly isEmpty = computed(() => this.itemCount() === 0);

  constructor() {
    // Read once the page is hydrated: the server renders an empty panier, and
    // the browser copy must not make the first client render disagree with it.
    afterNextRender(() => {
      const stored = this.readGuest();
      if (stored.length && !this.guestLines().length) this.guestLines.set(stored);
    });
    // Signing in moves the browser panier into the account.
    effect(() => {
      if (this.auth.user()) untracked(() => void this.refresh());
    });
  }

  /**
   * Loads the signed-in buyer's cart. A browser panier gathered before signing
   * in is added to it first, so nothing the visitor chose is lost.
   */
  async refresh(): Promise<Cart | null> {
    if (!isPlatformBrowser(this.platformId)) return null;
    const user = await this.auth.ensureLoaded();
    if (!user) {
      this.serverCart.set(null);
      return null;
    }
    const pending = this.guestLines();
    if (pending.length > 0) {
      this.setGuest([]);
      for (const line of pending) {
        try {
          await firstValueFrom(
            this.http.post<Cart>(
              `${this.apiUrl}/cart/items`,
              { productId: line.productId, quantity: line.quantity, formatValue: line.formatValue },
              { withCredentials: true },
            ),
          );
        } catch {
          // A product withdrawn since it was chosen is simply left out.
        }
      }
    }
    return this.run(() => this.http.get<Cart>(`${this.apiUrl}/cart`, { withCredentials: true }));
  }

  /**
   * Adds a catalogue product. A guest's line is kept in the browser with what
   * the panier page needs to show it.
   */
  addProduct(
    product: Product,
    point: ProductPricePoint,
    quantity = 1,
    formatValue?: string,
  ): Promise<Cart | null> {
    if (!this.isGuest()) return this.addItem(point.id, quantity, formatValue);
    const lines = this.guestLines();
    const existing = lines.find((line) => line.productId === point.id);
    if (existing) {
      this.setGuest(
        lines.map((line) =>
          line === existing
            ? withQuantity(
                { ...line, formatValue: formatValue ?? line.formatValue },
                line.quantity + quantity,
              )
            : line,
        ),
      );
    } else {
      const pack = point.saleMode === 'PACK_ONLY' && point.packQuantity ? point : null;
      const line: CartItem = {
        id: point.id,
        productId: point.id,
        productSlug: product.slug,
        productName: product.name,
        images: product.images.slice(0, 1).map(({ src, alt, width, height }) => ({
          src,
          alt,
          width,
          height,
        })),
        reference: product.formats.find((f) => f.reference)?.reference ?? null,
        formatValue: formatValue ?? null,
        quantity,
        unitPrice: point.price,
        lineTotal: null,
        currency: point.currency,
        saleMode: pack ? 'PACK_ONLY' : null,
        packQuantity: pack?.packQuantity ?? null,
        piecePrice: pack?.unitPrice ?? null,
        unitLabel: pack?.unitLabel ?? null,
        totalPieces: null,
      };
      this.setGuest([...lines, withQuantity(line, quantity)]);
    }
    return Promise.resolve(this.cart());
  }

  addItem(productId: string, quantity = 1, formatValue?: string): Promise<Cart | null> {
    return this.run(() =>
      this.http.post<Cart>(
        `${this.apiUrl}/cart/items`,
        { productId, quantity, formatValue: formatValue ?? null },
        { withCredentials: true },
      ),
    );
  }

  updateQuantity(itemId: string, quantity: number): Promise<Cart | null> {
    if (this.isGuest()) {
      this.setGuest(
        this.guestLines().map((line) => (line.id === itemId ? withQuantity(line, quantity) : line)),
      );
      return Promise.resolve(this.cart());
    }
    return this.run(() =>
      this.http.put<Cart>(
        `${this.apiUrl}/cart/items/${itemId}`,
        { quantity },
        { withCredentials: true },
      ),
    );
  }

  removeItem(itemId: string): Promise<Cart | null> {
    if (this.isGuest()) {
      this.setGuest(this.guestLines().filter((line) => line.id !== itemId));
      return Promise.resolve(this.cart());
    }
    return this.run(() =>
      this.http.delete<Cart>(`${this.apiUrl}/cart/items/${itemId}`, { withCredentials: true }),
    );
  }

  clear(): Promise<Cart | null> {
    if (this.isGuest()) {
      this.setGuest([]);
      return Promise.resolve(this.cart());
    }
    return this.run(() =>
      this.http.delete<Cart>(`${this.apiUrl}/cart`, { withCredentials: true }),
    );
  }

  /**
   * Converts the signed-in buyer's panier into an order or a demande de devis.
   *
   * The cart signal is refreshed afterwards because the server retires the
   * submitted one and the next add-to-cart opens a fresh, empty cart.
   */
  async submit(payload: QuoteSubmitPayload = {}): Promise<Quote> {
    this.loading.set(true);
    try {
      const quote = await firstValueFrom(
        this.http.post<Quote>(`${this.apiUrl}/cart/submit`, payload, { withCredentials: true }),
      );
      await this.refresh();
      return quote;
    } finally {
      this.loading.set(false);
    }
  }

  /** Sends the browser panier as a demande de devis, without an account. */
  async submitGuest(payload: GuestQuotePayload): Promise<Quote> {
    this.loading.set(true);
    try {
      const items = this.guestLines().map((line) => ({
        productId: line.productId,
        quantity: line.quantity,
        formatValue: line.formatValue,
      }));
      const quote = await firstValueFrom(
        this.http.post<Quote>(`${this.apiUrl}/quotes/guest`, { ...payload, items }),
      );
      this.setGuest([]);
      return quote;
    } finally {
      this.loading.set(false);
    }
  }

  myQuotes(): Promise<Quote[]> {
    return firstValueFrom(
      this.http.get<Quote[]>(`${this.apiUrl}/quotes/me`, { withCredentials: true }),
    );
  }

  private async run(call: () => ReturnType<HttpClient['get']>): Promise<Cart | null> {
    this.loading.set(true);
    try {
      const cart = (await firstValueFrom(call())) as Cart;
      this.serverCart.set(cart);
      return cart;
    } finally {
      this.loading.set(false);
    }
  }

  private setGuest(lines: readonly CartItem[]): void {
    this.guestLines.set(lines);
    if (!isPlatformBrowser(this.platformId)) return;
    try {
      if (lines.length) localStorage.setItem(GUEST_KEY, JSON.stringify(lines));
      else localStorage.removeItem(GUEST_KEY);
    } catch {
      // Private browsing or full storage: the panier still works for this visit.
    }
  }

  private readGuest(): readonly CartItem[] {
    if (!isPlatformBrowser(this.platformId)) return [];
    try {
      const raw = localStorage.getItem(GUEST_KEY);
      const parsed: unknown = raw ? JSON.parse(raw) : [];
      if (!Array.isArray(parsed)) return [];
      return (parsed as Partial<CartItem>[]).filter(
        (line): line is CartItem =>
          typeof line?.productId === 'string' &&
          typeof line.id === 'string' &&
          Number.isInteger(line.quantity) &&
          Array.isArray(line.images),
      );
    } catch {
      return [];
    }
  }
}

/** A line with a new quantity and the display total that follows from it. */
function withQuantity(line: CartItem, quantity: number): CartItem {
  const q = Math.max(1, Math.min(100000, Math.round(quantity)));
  return {
    ...line,
    quantity: q,
    lineTotal: line.unitPrice === null ? null : line.unitPrice * q,
    totalPieces: line.packQuantity ? line.packQuantity * q : null,
  };
}

/** The browser panier in the shape the server returns, so one page shows both. */
function guestCart(lines: readonly CartItem[]): Cart {
  return {
    id: 'guest',
    status: 'OPEN',
    items: lines,
    itemCount: lines.length,
    totalQuantity: lines.reduce((sum, line) => sum + line.quantity, 0),
    total: lines.reduce((sum, line) => sum + (line.lineTotal ?? 0), 0),
    currency: 'TND',
    hasUnpricedItems: lines.some((line) => line.unitPrice === null),
    updatedAt: '',
  };
}
