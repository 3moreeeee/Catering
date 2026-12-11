/* eslint-disable @typescript-eslint/unbound-method -- Angular's Validators are static, context-free functions. */
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  signal,
} from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { TranslocoDirective, TranslocoService } from '@jsverse/transloco';
import { AuthService } from '../../core/auth/auth.service';
import { CartService } from '../../core/cart/cart.service';
import { CartItem, Quote, QuoteKind } from '../../core/cart/cart.models';
import { PackTerms, PackText } from '../../shared/utils/pack-text.service';
import { imageKitMediaUrl } from '../../core/config/imagekit.generated';
import { LocalizedRouter } from '../../core/i18n/localized-router.service';
import { QuantityStepper } from '../../shared/components/quantity-stepper/quantity-stepper';
import { SHOW_PRICES } from '../../core/config/catalogue-display';

const PHONE_PATTERN = /^$|^[+0-9][0-9 .()/-]{5,28}$/;
/** "1234567/A/M/000", "1234567AAM000"… as the server accepts it. */
const TAX_ID_PATTERN = /^\s*[0-9A-Za-z][0-9A-Za-z /.-]{5,38}\s*$/;

/**
 * The panier, and its two exits.
 *
 * "Acheter" sends a direct order at the displayed prices; "Demander un devis"
 * asks for a negotiated offer, the path for large quantities. Neither form is
 * shown until the buyer picks one. Neither is a checkout: no payment is taken
 * on the site, and the commercial team confirms delivery and settlement
 * off-platform. Both are stored as a `Quote`, told apart by `kind`.
 */
@Component({
  selector: 'fk-cart-page',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, RouterLink, TranslocoDirective, QuantityStepper],
  templateUrl: './cart.page.html',
  styleUrl: './cart.page.scss',
})
export class CartPage {
  readonly showPrices = SHOW_PRICES;
  private readonly fb = inject(FormBuilder);
  private readonly links = inject(LocalizedRouter);
  private readonly transloco = inject(TranslocoService);
  readonly auth = inject(AuthService);
  readonly cartService = inject(CartService);
  readonly pack = inject(PackText);
  /** A stored catalogue path is served from ImageKit; an absolute URL is kept. */
  readonly mediaUrl = imageKitMediaUrl;

  readonly cart = this.cartService.cart;
  readonly busy = this.cartService.loading;
  readonly error = signal('');
  readonly submitted = signal<Quote | null>(null);
  /** The e-mail a guest's answer will go to, repeated on the confirmation. */
  readonly sentTo = signal('');
  readonly mode = signal<'choose' | QuoteKind>('choose');
  readonly loginUrl = this.links.url('login');
  readonly catalogUrl = this.links.url('products');

  readonly lines = computed(() => this.cart()?.items ?? []);
  readonly isEmpty = computed(() => this.lines().length === 0);

  /** No account is needed: a guest's panier lives in the browser. */
  readonly guest = this.cartService.isGuest;
  readonly cartUrl = this.links.url('cart');

  readonly quoteForm = this.fb.nonNullable.group({
    contactName: ['', Validators.maxLength(200)],
    companyName: ['', Validators.maxLength(180)],
    /** Matricule fiscal: required on every demande, its shape only is checked. */
    taxId: ['', [Validators.required, Validators.pattern(TAX_ID_PATTERN)]],
    contactEmail: ['', [Validators.email, Validators.maxLength(254)]],
    contactPhone: ['', Validators.pattern(PHONE_PATTERN)],
    deliveryCity: ['', Validators.maxLength(120)],
    message: ['', Validators.maxLength(2000)],
    /** Honeypot: hidden from people, so only a robot fills it. */
    website: [''],
  });

  constructor() {
    void this.cartService.refresh();

    // Start from the account's own details so a signed-in buyer rarely has to
    // type anything; only an untouched form is filled, never the buyer's edits.
    effect(() => {
      const user = this.auth.user();
      if (!user || this.quoteForm.dirty) return;
      const name = [user.firstName, user.lastName].filter(Boolean).join(' ');
      this.quoteForm.patchValue({
        contactName: name,
        companyName: user.companyName ?? '',
        contactPhone: user.phone ?? '',
      });
    });
  }

  /**
   * Formats a price, or returns the "prix sur demande" label when there is none.
   * A missing price is never rendered as 0.
   */
  price(value: number | null, currency = 'TND'): string {
    return this.pack.price(value, currency);
  }

  /** Pack terms of a line, when it is sold by the pack; its quantity then counts packs. */
  packOf(line: CartItem): PackTerms | null {
    if (line.saleMode !== 'PACK_ONLY' || !line.packQuantity) return null;
    return {
      unitPrice: line.piecePrice ?? 0,
      packQuantity: line.packQuantity,
      unitLabel: line.unitLabel ?? 'piece',
    };
  }

  /**
   * Opens the order or quote form. An order needs a phone and a delivery city;
   * a guest, who has no account to answer, gives a name, an e-mail and a phone.
   */
  choose(kind: QuoteKind): void {
    const { contactName, contactEmail, contactPhone, deliveryCity } = this.quoteForm.controls;
    const guest = this.guest();
    contactName.setValidators(
      guest ? [Validators.required, Validators.maxLength(200)] : Validators.maxLength(200),
    );
    contactEmail.setValidators(
      guest
        ? [Validators.required, Validators.email, Validators.maxLength(254)]
        : [Validators.email, Validators.maxLength(254)],
    );
    contactPhone.setValidators(
      kind === 'ORDER' || guest
        ? [Validators.required, Validators.pattern(PHONE_PATTERN)]
        : Validators.pattern(PHONE_PATTERN),
    );
    deliveryCity.setValidators(
      kind === 'ORDER'
        ? [Validators.required, Validators.maxLength(120)]
        : Validators.maxLength(120),
    );
    for (const control of [contactName, contactEmail, contactPhone, deliveryCity]) {
      control.updateValueAndValidity();
    }
    this.error.set('');
    this.mode.set(kind);
  }

  back(): void {
    this.error.set('');
    this.mode.set('choose');
  }

  async changeQuantity(itemId: string, quantity: number): Promise<void> {
    if (quantity < 1) return;
    this.error.set('');
    try {
      await this.cartService.updateQuantity(itemId, quantity);
    } catch {
      this.error.set(this.transloco.translate('cart.errorGeneric'));
    }
  }

  async remove(itemId: string): Promise<void> {
    this.error.set('');
    try {
      await this.cartService.removeItem(itemId);
    } catch {
      this.error.set(this.transloco.translate('cart.errorGeneric'));
    }
  }

  async clear(): Promise<void> {
    this.error.set('');
    try {
      await this.cartService.clear();
    } catch {
      this.error.set(this.transloco.translate('cart.errorGeneric'));
    }
  }

  async submit(): Promise<void> {
    const kind = this.mode();
    if (kind === 'choose' || this.quoteForm.invalid || this.isEmpty()) return;
    this.error.set('');
    try {
      const { contactEmail, website, ...details } = this.quoteForm.getRawValue();
      const guest = this.guest();
      const quote = guest
        ? await this.cartService.submitGuest({ ...details, contactEmail, website })
        : await this.cartService.submit({ ...details, kind });
      this.sentTo.set(guest ? contactEmail : '');
      this.submitted.set(quote);
      this.quoteForm.reset();
      this.mode.set('choose');
    } catch (error) {
      const code = AuthService.errorCode(error);
      const key =
        code === 'order_unpriced' || code === 'order_contact_required'
          ? `cart.order.errors.${code}`
          : code === 'too_many_requests'
            ? 'cart.guest.errorTooMany'
            : code === 'product_not_found'
              ? 'cart.guest.errorWithdrawn'
              : 'cart.errorSubmit';
      this.error.set(this.transloco.translate(key));
    }
  }
}
