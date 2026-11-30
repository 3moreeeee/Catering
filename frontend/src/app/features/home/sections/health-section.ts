import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { forkJoin, map } from 'rxjs';
import { LocalizedRouter } from '../../../core/i18n/localized-router.service';
import { CATEGORIES } from '../../../data/categories.data';
import { PRODUCT_REPOSITORY } from '../../../data/repositories/catalog.repository';
import { Product } from '../../../shared/models/catalog.model';
import { LocalizedTextPipe } from '../../../shared/pipes/localized-text.pipe';

/**
 * The single-use range a clinic, a hospital or a laboratory buys: gloves, masks,
 * gowns, caps and overshoes. Real catalogue products, looked up by slug; one the
 * catalogue no longer lists simply drops out.
 */
const CARE_PRODUCTS = [
  'gants-en-nitrile-bleus-boite-de-100',
  'masque-de-protection-bleu',
  'blouse-jetable',
  'coiffe-de-protection',
  'surchaussures-en-plastique-bleu-lot-de-100',
  'gants-en-latex-boite-de-100',
] as const;

/** Where the range is used, each with a small line icon (24×24, stroked). */
const PLACES = [
  { id: 'clinics', icon: 'M4 20V8l8-4 8 4v12M9 20v-5h6v5M12 8v4M10 10h4' },
  { id: 'hospitals', icon: 'M3 20h18M5 20V6h14v14M12 9v5M9.5 11.5h5M9 20v-3h6v3' },
  { id: 'labs', icon: 'M9 3h6M10 3v6l-5 9a2 2 0 0 0 1.8 3h10.4a2 2 0 0 0 1.8-3l-5-9V3M7.5 14h9' },
  {
    id: 'pharma',
    icon: 'M10.5 20.5a5 5 0 0 1-7-7l6-6a5 5 0 0 1 7 7l-6 6ZM7.5 10.5l6 6',
  },
] as const;

/**
 * "Santé & laboratoires": the hygiene division as clinics and laboratories see
 * it, so the storefront does not read as food distribution only.
 */
@Component({
  selector: 'fk-health-section',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, TranslocoDirective, LocalizedTextPipe],
  template: `
    <ng-container *transloco="let t">
      <section class="health container" aria-labelledby="home-health-title" data-tone="hygiene">
        <div class="health__panel">
          <!-- The promise, on the division's deep violet. -->
          <div class="health__intro">
            <svg class="health__mark" viewBox="0 0 24 24" aria-hidden="true">
              <path d="M9 2.5h6v6.5h6.5v6H15v6.5H9V15H2.5V9H9V2.5Z" />
            </svg>
            <p class="health__eyebrow">
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path d="M9.5 3.5h5v6h6v5h-6v6h-5v-6h-6v-5h6v-6Z" />
              </svg>
              {{ t('home.health.eyebrow') }}
            </p>
            <h2 id="home-health-title" class="health__title">{{ t('home.health.title') }}</h2>
            <p class="health__lead">{{ t('home.health.lead') }}</p>

            <ul class="health__places" [attr.aria-label]="t('home.health.placesLabel')">
              @for (place of places; track place.id) {
                <li>
                  <span class="health__place-icon" aria-hidden="true">
                    <svg viewBox="0 0 24 24"><path [attr.d]="place.icon" /></svg>
                  </span>
                  {{ t('home.health.places.' + place.id) }}
                </li>
              }
            </ul>

            <a class="health__cta" [routerLink]="hygieneLink()">
              {{ t('home.health.cta') }}
              <span class="health__cta-arrow" aria-hidden="true">→</span>
            </a>
          </div>

          <!-- Six real products, every card the same size. -->
          <ul class="health__grid" [attr.aria-label]="t('home.health.productsLabel')">
            @for (product of products(); track product.id; let i = $index) {
              <li class="health__item" [style.--i]="i">
                <a class="health__tile" [routerLink]="productLink(product)">
                  <span class="health__photo">
                    @if (product.images[0]; as image) {
                      <img [src]="image.src" alt="" width="320" height="320" loading="lazy" />
                    }
                  </span>
                  <span class="health__name">{{ product.name | localized }}</span>
                  <span class="health__go" aria-hidden="true">→</span>
                </a>
              </li>
            } @empty {
              @for (slot of placeholders; track slot) {
                <li class="health__item health__item--loading" aria-hidden="true">
                  <span class="health__tile"><span class="health__photo"></span></span>
                </li>
              }
            }
          </ul>
        </div>
      </section>
    </ng-container>
  `,
  styleUrl: './health-section.scss',
})
export class HealthSection {
  private readonly links = inject(LocalizedRouter);
  private readonly repo = inject(PRODUCT_REPOSITORY);

  readonly places = PLACES;
  /** Holds the grid's place while the six products load. */
  readonly placeholders = [0, 1, 2, 3, 4, 5];

  readonly products = toSignal(
    forkJoin(CARE_PRODUCTS.map((slug) => this.repo.byProductSlug(slug))).pipe(
      map((found): readonly Product[] =>
        found.filter((p): p is Product => !!p && p.images.length > 0),
      ),
    ),
    { initialValue: [] as readonly Product[] },
  );

  private readonly hygieneSlug = CATEGORIES.find((c) => c.id === 'hygiene')?.slug ?? 'hygiene';
  readonly hygieneLink = computed(() => this.links.path(`products/${this.hygieneSlug}`));

  productLink(product: Product): string[] {
    return this.links.path(`products/${this.hygieneSlug}/${product.slug}`);
  }
}
