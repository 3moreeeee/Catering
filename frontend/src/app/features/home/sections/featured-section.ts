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
  viewChild,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { toSignal } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { forkJoin, map } from 'rxjs';
import { LocalizedRouter } from '../../../core/i18n/localized-router.service';
import { CATEGORIES } from '../../../data/categories.data';
import { PRODUCT_REPOSITORY } from '../../../data/repositories/catalog.repository';
import { CategoryId, Product } from '../../../shared/models/catalog.model';
import { LocalizedText } from '../../../shared/models/localized-text.model';
import { ProductCard } from '../../../shared/components/cards/product-card';
import { LocalizedTextPipe } from '../../../shared/pipes/localized-text.pipe';
import { CAMPAIGN_EXCLUDED_BRANDS } from './hero-slides';

/** Products shown per family: one row at desktop width. */
const PER_FAMILY = 4;

/** How long one family stays before the next one comes in. */
export const SELECTION_AUTOPLAY_MS = 2000;

interface FamilyChoice {
  readonly id: string;
  readonly category: CategoryId;
  /** Leaf families the catalogue API filters on. */
  readonly subs: readonly string[];
  /** Narrows the family to one product line ("70cl", "THAI PRIDE"). */
  readonly q?: string;
  /** Keeps only this exact format, so every card of the row is the same size. */
  readonly format?: string;
  readonly label: LocalizedText;
}

/**
 * Groups of the same kind, brand and size: every syrup of the row is a 70 cl
 * MONIN bottle, every sauce a 295 ml THAI PRIDE bottle. Each group was checked
 * against the catalogue to hold at least four photographed products. MONIN
 * comes first, in the order the client asked: 70 cl syrups, fruit purées,
 * 25 cl syrups; the other divisions follow.
 */
const FAMILIES: readonly FamilyChoice[] = [
  {
    id: 'monin-70',
    category: 'monin',
    subs: ['syrups'],
    q: '70cl',
    format: '70 cl',
    label: { fr: 'Sirops MONIN 70 cl', en: 'MONIN syrups 70 cl' },
  },
  {
    id: 'purees',
    category: 'monin',
    subs: ['fruit-purees'],
    format: 'Pack de 4',
    label: { fr: 'Purées de fruits MONIN', en: 'MONIN fruit purées' },
  },
  {
    id: 'monin-25',
    category: 'monin',
    subs: ['syrups'],
    q: '25cl',
    format: '25 cl',
    label: { fr: 'Sirops MONIN 25 cl', en: 'MONIN syrups 25 cl' },
  },
  {
    id: 'thai-295',
    category: 'food',
    subs: ['asian-sauces'],
    q: '295',
    format: '295 ml',
    label: { fr: 'Sauces THAI PRIDE 295 ml', en: 'THAI PRIDE sauces 295 ml' },
  },
  {
    id: 'picks',
    category: 'packaging',
    subs: ['picks'],
    format: 'Pack de 100',
    label: { fr: 'Piques décoratives', en: 'Decorative picks' },
  },
  {
    id: 'polycarbonate',
    category: 'packaging',
    subs: ['glassware'],
    q: 'polycarbonate',
    format: 'Pack de 50',
    label: { fr: 'Verres en polycarbonate', en: 'Polycarbonate glasses' },
  },
];

interface Family extends FamilyChoice {
  readonly products: readonly Product[];
  readonly total: number;
}

/**
 * "À découvrir dans le catalogue": one product family at a time, four of its
 * products side by side. The row moves on to the next family by itself every
 * three seconds while it is on screen; the chips and the arrows move between
 * families by hand; the link under the row opens the whole family in the
 * catalogue.
 *
 * The rotation stops while the pointer rests on the products, while keyboard
 * focus is inside the section, when the tab is hidden, for visitors who ask for
 * reduced motion, and when the pause button is pressed.
 */
@Component({
  selector: 'fk-featured-section',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, TranslocoDirective, ProductCard, LocalizedTextPipe],
  templateUrl: './featured-section.html',
  styleUrl: './featured-section.scss',
})
export class FeaturedSection implements OnDestroy {
  private readonly links = inject(LocalizedRouter);
  private readonly productRepo = inject(PRODUCT_REPOSITORY);
  private readonly document = inject(DOCUMENT);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly chips = viewChild<ElementRef<HTMLElement>>('chips');

  /** Families that came back with enough photographed products to fill a row. */
  readonly families = toSignal(
    forkJoin(
      FAMILIES.map((family) =>
        this.productRepo
          .list({
            categories: [family.category],
            subcategories: family.subs,
            ...(family.q ? { q: family.q } : {}),
            sort: 'relevance',
            page: 1,
          })
          .pipe(
            map((page): Family => ({
              ...family,
              products: page.items
                .filter(
                  (p) =>
                    p.images.length > 0 &&
                    !(p.brandId && CAMPAIGN_EXCLUDED_BRANDS.has(p.brandId)) &&
                    (!family.format || p.formats.some((f) => f.value === family.format)),
                )
                .slice(0, PER_FAMILY),
              total: page.total,
            })),
          ),
      ),
    ).pipe(map((families): readonly Family[] => families.filter((f) => f.products.length >= 3))),
    { initialValue: [] as readonly Family[] },
  );

  readonly active = signal(0);
  readonly current = computed(() => this.families()[this.active()] ?? null);

  readonly userPaused = signal(false);
  private readonly reducedMotion = signal(false);
  private readonly hovered = signal(false);
  private readonly keyboardFocus = signal(false);
  private readonly pageVisible = signal(true);
  private readonly inView = signal(false);
  private observer: IntersectionObserver | null = null;

  readonly autoplaying = computed(
    () =>
      this.inView() &&
      this.pageVisible() &&
      !this.reducedMotion() &&
      !this.userPaused() &&
      !this.hovered() &&
      !this.keyboardFocus() &&
      this.families().length > 1,
  );
  readonly autoplayMs = SELECTION_AUTOPLAY_MS;

  constructor() {
    afterNextRender(() => {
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

    // Re-armed on every change of family, so a choice by hand gets a full interval.
    effect((onCleanup) => {
      const active = this.active();
      if (!this.autoplaying()) return;
      const timer = setTimeout(() => this.select(active + 1), SELECTION_AUTOPLAY_MS);
      onCleanup(() => clearTimeout(timer));
    });

    // Keeps the current chip in sight on a phone, where the chips scroll
    // sideways, without ever scrolling the page itself.
    effect(() => {
      const index = this.active();
      const strip = this.chips()?.nativeElement;
      const chip = strip?.children.item(index) as HTMLElement | null | undefined;
      if (!strip || !chip) return;
      const left = chip.offsetLeft - strip.offsetLeft - 16;
      if (left < strip.scrollLeft || left + chip.offsetWidth + 32 > strip.scrollLeft + strip.clientWidth) {
        strip.scrollTo({ left: Math.max(0, left), behavior: this.reducedMotion() ? 'auto' : 'smooth' });
      }
    });
  }

  ngOnDestroy(): void {
    this.observer?.disconnect();
    this.document.removeEventListener('visibilitychange', this.onVisibility);
  }

  private readonly onVisibility = (): void => {
    this.pageVisible.set(this.document.visibilityState === 'visible');
  };

  togglePause(): void {
    this.userPaused.update((paused) => !paused);
  }

  setHovered(value: boolean): void {
    this.hovered.set(value);
  }

  /** Only keyboard focus pauses: a clicked chip keeps focus and must not stop the row. */
  onFocusIn(event: FocusEvent): void {
    this.keyboardFocus.set((event.target as HTMLElement).matches(':focus-visible'));
  }

  onFocusOut(event: FocusEvent): void {
    const section = event.currentTarget as HTMLElement;
    if (!section.contains(event.relatedTarget as Node | null)) this.keyboardFocus.set(false);
  }

  select(index: number): void {
    const count = this.families().length;
    if (!count) return;
    this.active.set(((index % count) + count) % count);
  }

  familyLink(family: Family): string[] {
    const slug = CATEGORIES.find((c) => c.id === family.category)?.slug ?? family.category;
    return this.links.path(`products/${slug}`);
  }

  /** The catalogue's own filters, as its URL carries them. */
  familyQuery(family: Family): Record<string, string> {
    return { sub: family.subs.join(','), ...(family.q ? { q: family.q } : {}) };
  }

  to(path: string): string[] {
    return this.links.path(path);
  }
}
