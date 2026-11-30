import { SHOW_PRICES } from '../../../core/config/catalogue-display';
import { DOCUMENT } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnDestroy,
  afterNextRender,
  computed,
  effect,
  inject,
  signal,
} from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { Observable, forkJoin, map, of, switchMap, tap } from 'rxjs';
import { PricingService } from '../../../core/cart/pricing.service';
import { LocalizedRouter } from '../../../core/i18n/localized-router.service';
import { PRODUCT_REPOSITORY } from '../../../data/repositories/catalog.repository';
import { Product } from '../../../shared/models/catalog.model';
import { FrenchTypographyPipe } from '../../../shared/pipes/french-typography.pipe';
import { LocalizedTextPipe } from '../../../shared/pipes/localized-text.pipe';
import { PackText, packTermsOf } from '../../../shared/utils/pack-text.service';
import { uniformImageFit } from '../../../shared/utils/product-image-fit';

/** How long one trade stays before the next one comes in. */
export const VITRINE_AUTOPLAY_MS = 2000;

interface Hotspot {
  readonly slug: string;
  /** Where the product stands in the photograph, in percent. */
  readonly x: number;
  readonly y: number;
}

interface Scene {
  readonly key: string;
  /** i18n prefix holding title, lead, cta and alt. */
  readonly copy: string;
  /** Catalogue URL parameters of this trade's selection. */
  readonly params: Readonly<Record<string, string>>;
  /** File stem under /img/home/vitrine/v5: 1800px `.webp` and `-1000.webp`. */
  readonly image: string;
  readonly hotspots: readonly Hotspot[];
}

const SCENES: readonly Scene[] = [
  {
    key: 'restaurants',
    copy: 'home.sectors.cards.restaurants',
    params: { industry: 'restaurants' },
    image: 'restaurants',
    hotspots: [
      { slug: 'mayonnaise-mayor-riche-cremeuse-350-ml', x: 38, y: 57 },
      { slug: 'moutarde-de-dijon-dijona-200g', x: 71, y: 70 },
      { slug: 'sirop-de-fraise-monin-25cl', x: 88, y: 45 },
      { slug: 'ketchup-mayor-350-ml', x: 27, y: 63 },
      { slug: 'sirop-de-citron-vert-monin-70cl', x: 8.5, y: 50 },
    ],
  },
  {
    key: 'hotels',
    copy: 'home.sectors.cards.hotels',
    params: { industry: 'hotels' },
    image: 'hotels',
    hotspots: [
      { slug: 'bol-a-salade-kraft-avec-couvercle', x: 41.5, y: 57 },
      { slug: 'gobelet-et-couvercle-en-pet-350ml', x: 59.5, y: 66 },
      { slug: 'puree-de-fruit-de-la-passion-monin', x: 74, y: 50 },
      { slug: 'puree-de-mangue-monin', x: 10, y: 47 },
      { slug: 'paille-en-papier-rouge-et-blanc', x: 21.5, y: 61 },
    ],
  },
  {
    key: 'industry',
    copy: 'home.sectors.cards.industry',
    params: { industry: 'food-production' },
    image: 'industry',
    hotspots: [
      { slug: 'gants-en-nitrile-bleus-boite-de-100', x: 49, y: 69 },
      { slug: 'coiffe-de-protection', x: 65.5, y: 65 },
      { slug: 'barquette-a-sushi-224x142x30mm', x: 88, y: 69 },
      { slug: 'barquette-micro-ondable-3-compartiments', x: 10, y: 73 },
      { slug: 'calot-raye-bleu', x: 35.5, y: 75 },
    ],
  },
  {
    key: 'idea',
    copy: 'home.sectors.idea',
    params: { q: 'verrine' },
    image: 'dessert',
    hotspots: [
      // The verrine opens first: its card sits inside the band, where the
      // purée's, high on the bottle, would rise over the title.
      { slug: 'verrine-cube-100-ml', x: 65, y: 74 },
      { slug: 'puree-de-fraise-monin-1-32-kg', x: 55.5, y: 42 },
      { slug: 'cuillere-chinoise-transparente-ds02', x: 84, y: 87 },
      { slug: 'sauce-caramel-monin-1-89-l', x: 10, y: 45 },
      { slug: 'sauce-chocolat-noir-monin-1-89-l', x: 22.5, y: 45 },
      { slug: 'coupe-avec-base-70-ml-les-100-pieces', x: 36, y: 72 },
    ],
  },
];

interface PlacedProduct extends Hotspot {
  readonly product: Product;
}

interface LoadedScene {
  readonly key: string;
  readonly placed: readonly PlacedProduct[];
}

/**
 * "La vitrine": one large photograph per trade, in the company's colours, with
 * its real products standing in it. A marker on each product opens its live
 * name, format and price; a product withdrawn from the catalogue simply loses
 * its marker. Phones, where markers would be too small, get the same products
 * as a list under the photograph.
 */
@Component({
  selector: 'fk-sectors-section',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, TranslocoDirective, LocalizedTextPipe, FrenchTypographyPipe],
  templateUrl: './sectors-section.html',
  styleUrl: './sectors-section.scss',
})
export class SectorsSection implements OnDestroy {
  private readonly document = inject(DOCUMENT);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly links = inject(LocalizedRouter);
  private readonly repo = inject(PRODUCT_REPOSITORY);
  private readonly pricing = inject(PricingService);
  private readonly pack = inject(PackText);

  readonly scenes = SCENES;
  readonly activeKey = signal(SCENES[0]!.key);
  readonly openSlug = signal(SCENES[0]!.hotspots[0]!.slug);
  readonly current = computed(
    () => SCENES.find((scene) => scene.key === this.activeKey()) ?? SCENES[0]!,
  );

  private readonly loaded = new Map<string, LoadedScene>();
  private readonly latest = toSignal(
    toObservable(this.activeKey).pipe(switchMap((key) => this.load(key))),
    { initialValue: null },
  );

  /** The active scene's products, empty while they are on their way. */
  readonly placed = computed(() => {
    const scene = this.latest();
    return scene?.key === this.activeKey() ? scene.placed : [];
  });

  private readonly reducedMotion = signal(false);
  private readonly hovered = signal(false);
  private readonly keyboardFocus = signal(false);
  private readonly pageVisible = signal(true);
  private readonly inView = signal(false);
  private observer: IntersectionObserver | null = null;

  /**
   * The trades turn on their own while the vitrine is on screen; a pointer on
   * the photograph or keyboard focus holds the current one, so its products
   * can be read, and reduced motion keeps it still.
   */
  readonly autoplayMs = VITRINE_AUTOPLAY_MS;
  readonly autoplaying = computed(
    () =>
      this.inView() &&
      this.pageVisible() &&
      !this.reducedMotion() &&
      !this.hovered() &&
      !this.keyboardFocus(),
  );

  constructor() {
    afterNextRender(() => {
      // The other trades' products are fetched up front, so their markers are
      // there the moment the vitrine turns to them.
      for (const scene of SCENES.slice(1)) this.load(scene.key).subscribe();

      const view = this.document.defaultView;
      this.reducedMotion.set(view?.matchMedia('(prefers-reduced-motion: reduce)').matches ?? false);
      this.pageVisible.set(this.document.visibilityState === 'visible');
      this.document.addEventListener('visibilitychange', this.onVisibility);
      if (view && 'IntersectionObserver' in view) {
        this.observer = new IntersectionObserver(
          (entries) => this.inView.set(entries.some((entry) => entry.isIntersecting)),
          { threshold: 0.35 },
        );
        this.observer.observe(this.host.nativeElement);
      }
    });

    // Re-armed on every change of trade, so a choice by hand gets a full interval.
    effect((onCleanup) => {
      const key = this.activeKey();
      if (!this.autoplaying()) return;
      const timer = setTimeout(() => {
        const index = SCENES.findIndex((scene) => scene.key === key);
        this.select(SCENES[(index + 1) % SCENES.length]!.key);
      }, VITRINE_AUTOPLAY_MS);
      onCleanup(() => clearTimeout(timer));
    });
  }

  ngOnDestroy(): void {
    this.observer?.disconnect();
    this.document.removeEventListener('visibilitychange', this.onVisibility);
  }

  private readonly onVisibility = (): void => {
    this.pageVisible.set(this.document.visibilityState === 'visible');
  };

  setHovered(value: boolean): void {
    this.hovered.set(value);
  }

  /** Only keyboard focus holds the vitrine: a clicked tab keeps focus and must not stop it. */
  onFocusIn(event: FocusEvent): void {
    this.keyboardFocus.set((event.target as HTMLElement).matches(':focus-visible'));
  }

  onFocusOut(event: FocusEvent): void {
    const section = event.currentTarget as HTMLElement;
    if (!section.contains(event.relatedTarget as Node | null)) this.keyboardFocus.set(false);
  }

  private load(key: string): Observable<LoadedScene> {
    const known = this.loaded.get(key);
    if (known) return of(known);
    const scene = SCENES.find((candidate) => candidate.key === key) ?? SCENES[0]!;
    return forkJoin(scene.hotspots.map((spot) => this.repo.byProductSlug(spot.slug))).pipe(
      map((products) => ({
        key,
        placed: scene.hotspots.flatMap((spot, index) => {
          const product = products[index];
          return product ? [{ ...spot, product }] : [];
        }),
      })),
      tap((result) => this.loaded.set(key, result)),
    );
  }

  select(key: string): void {
    this.activeKey.set(key);
    const scene = SCENES.find((candidate) => candidate.key === key);
    if (scene) this.openSlug.set(scene.hotspots[0]!.slug);
  }

  /** The product's price as displayed, or null when none is published. */
  priceLabel(product: Product): string | null {
    if (!SHOW_PRICES) return null;
    const point = this.pricing.priceOf(product.id);
    return point ? this.pack.price(point.price, point.currency) : null;
  }

  isPack(product: Product): boolean {
    const point = this.pricing.priceOf(product.id);
    return packTermsOf(point) !== null && point?.price !== null;
  }

  fit(product: Product) {
    return uniformImageFit(product.images[0]);
  }

  link(product: Product): string[] {
    return this.links.path(`products/${product.categoryId}/${product.slug}`);
  }

  to(path: string): string[] {
    return this.links.path(path);
  }

  onTabKeydown(event: KeyboardEvent): void {
    const keys = SCENES.map((scene) => scene.key);
    const index = keys.indexOf(this.activeKey());
    const moves: Readonly<Record<string, number>> = {
      // The list stands in a column on a wide screen and in a row on a phone.
      ArrowRight: (index + 1) % keys.length,
      ArrowDown: (index + 1) % keys.length,
      ArrowLeft: (index - 1 + keys.length) % keys.length,
      ArrowUp: (index - 1 + keys.length) % keys.length,
      Home: 0,
      End: keys.length - 1,
    };
    const next = keys[moves[event.key] ?? -1];
    if (!next) return;
    event.preventDefault();
    this.select(next);
    (event.currentTarget as HTMLElement)
      .closest('[role="tablist"]')
      ?.querySelector<HTMLButtonElement>(`#scene-tab-${next}`)
      ?.focus();
  }
}
