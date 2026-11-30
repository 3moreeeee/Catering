import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { CatalogStats } from '../../catalog/catalog-stats.service';
import { LocalizedRouter } from '../../i18n/localized-router.service';
import { LocalizedTextPipe } from '../../../shared/pipes/localized-text.pipe';
import { Category, Subcategory } from '../../../shared/models/catalog.model';
import { familyImage } from '../../../features/catalog/family-images';

/**
 * Desktop products mega menu.
 *
 * Everything inside is real markup — headings, links and text. Nothing is
 * revealed by hover alone, and the whole panel is reachable by keyboard in
 * document order. Escape closes it (handled by the header host listener).
 */
@Component({
  selector: 'fk-mega-menu',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, TranslocoDirective, LocalizedTextPipe],
  templateUrl: './mega-menu.html',
  styleUrl: './mega-menu.scss',
})
export class MegaMenu {
  readonly categories = input.required<readonly Category[]>();
  /** Null while unknown; the number is then left out rather than showing a wrong one. */
  readonly productCount = input.required<number | null>();
  readonly dismiss = output<void>();

  private readonly links = inject(LocalizedRouter);
  readonly stats = inject(CatalogStats);

  /**
   * Pictures per division, composed from the catalogue's own cut-out product
   * photographs (public/img/home/menu/{division}-{n}.webp).
   */
  readonly pictures = [1, 2, 3] as const;

  /** A real product photograph for the family, or for its first sub-family that has one. */
  thumb(sub: Subcategory): string | null {
    const own = familyImage(sub.id);
    if (own) return own.src;
    for (const child of sub.children ?? []) {
      const image = familyImage(child.id);
      if (image) return image.src;
    }
    return null;
  }

  to(path: string): string[] {
    return this.links.path(path);
  }
}
