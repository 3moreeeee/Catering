import { CategoryId } from '../../../shared/models/catalog.model';

/** One promotional banner. All visible text lives in i18n, under `home.hero.slides.<id>`. */
export interface HeroSlide {
  readonly id: string;
  /** File stem under /img/home/banners: `-2000`, `-1280` and `-mobile` variants exist. */
  readonly image: string;
  /** The division it promotes; absent for the whole range, whose button opens the catalogue. */
  readonly categoryId?: CategoryId;
  /** Catalogue slug the call to action opens; the division is the fallback if it disappears. */
  readonly productSlug?: string;
  /**
   * A division's whole-width photograph (/img/home/banners/family/<stem>.webp,
   * 2000×667, and -1000.webp). Its text (`.lead` too) sits in the clear space on
   * the left, and a click anywhere on it opens the division.
   */
  readonly banner?: string;
}

/** Brands withdrawn from this campaign; their products stay in the catalogue. */
export const CAMPAIGN_EXCLUDED_BRANDS: ReadonlySet<string> = new Set(['emporium', 'varvello']);

export const HERO_SLIDES: readonly HeroSlide[] = [
  // The whole range first: real products of all four divisions on one counter.
  { id: 'gamme', image: 'gamme' },
  // Then one whole photograph per division, in the storefront's order.
  { id: 'food', image: 'food', categoryId: 'food', banner: 'food' },
  { id: 'packaging', image: 'packaging', categoryId: 'packaging', banner: 'packaging' },
  { id: 'monin', image: 'monin', categoryId: 'monin', banner: 'monin' },
  { id: 'hygiene', image: 'hygiene', categoryId: 'hygiene', banner: 'hygiene' },
];
