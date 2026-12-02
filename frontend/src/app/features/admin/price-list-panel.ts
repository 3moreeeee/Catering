import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe, isPlatformBrowser } from '@angular/common';
import { ChangeDetectionStrategy, Component, PLATFORM_ID, inject, output, signal } from '@angular/core';
import { TranslocoDirective, TranslocoService } from '@jsverse/transloco';
import { AdminApiService, PriceList } from '../../core/admin/admin-api.service';

/**
 * "Liste de prix (PDF)": the PDF the quote agent prices every devis from.
 * Uploading it reads its rows; a new edition with the same title replaces
 * the old one, and an old list can be removed so its prices stop counting.
 */
@Component({
  selector: 'fk-price-list-panel',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoDirective, DatePipe],
  template: `
    <section class="account-card price-pdf" *transloco="let t; read: 'dashboard.agent.pdf'">
      <div class="price-pdf__head">
        <div>
          <h2 class="h4">{{ t('title') }}</h2>
          <p class="u-muted">{{ t('lead') }}</p>
        </div>
        <label class="btn btn--primary price-pdf__upload" [class.is-busy]="busy()">
          <input
            class="u-visually-hidden"
            type="file"
            accept="application/pdf,.pdf"
            multiple
            [disabled]="busy()"
            (change)="upload($event)"
          />
          {{ busy() ? t('reading') : t('upload') }}
        </label>
      </div>

      @if (lists().length) {
        <ul class="price-pdf__list">
          @for (list of lists(); track list.listName) {
            <li class="price-pdf__item">
              <span class="price-pdf__name">
                <strong>{{ list.listName }}</strong>
                <small class="u-muted">{{ list.sourceFile }} · {{ list.uploadedAt | date: 'dd/MM/yyyy HH:mm' }}</small>
              </span>
              <span class="u-nums">{{ t('rows', { count: list.rows }) }}</span>
              @if (confirm() === list.listName) {
                <span class="price-pdf__confirm">
                  {{ t('confirmDelete') }}
                  <button class="btn btn--sm btn--secondary is-danger" type="button" (click)="remove(list)">
                    {{ t('yes') }}
                  </button>
                  <button class="btn btn--sm btn--ghost" type="button" (click)="confirm.set(null)">{{ t('no') }}</button>
                </span>
              } @else {
                <button class="btn btn--sm btn--ghost" type="button" (click)="confirm.set(list.listName)">
                  {{ t('delete') }}
                </button>
              }
            </li>
          }
        </ul>
      } @else if (loaded()) {
        <p class="account-status is-error">{{ t('empty') }}</p>
      }

      @if (notice(); as n) {
        <p class="account-status" [class.is-error]="!n.ok" [class.is-success]="n.ok" role="status">{{ n.text }}</p>
      }
    </section>
  `,
  styles: `
    .price-pdf {
      display: grid;
      gap: var(--sp-4);
    }
    .price-pdf h2,
    .price-pdf p {
      margin: 0;
    }
    .price-pdf__head {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-4);
      align-items: start;
      justify-content: space-between;
    }
    .price-pdf__head > div {
      display: grid;
      gap: var(--sp-1);
      max-width: 40rem;
    }
    .price-pdf__upload {
      cursor: pointer;
    }
    .price-pdf__upload.is-busy {
      opacity: 0.7;
      cursor: progress;
    }
    .price-pdf__list {
      display: grid;
      gap: var(--sp-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .price-pdf__item {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto auto;
      gap: var(--sp-3);
      align-items: center;
      padding: var(--sp-3) var(--sp-4);
      border: 1px solid var(--border-hairline);
      border-radius: var(--r-sm);
      background: var(--surface-page, #fff);
    }
    .price-pdf__name {
      display: grid;
      min-width: 0;
    }
    .price-pdf__name small {
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .price-pdf__confirm {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-2);
      align-items: center;
      font-size: var(--fs-sm);
    }
    .is-danger {
      border-color: #b42318;
      color: #b42318;
    }
    @media (max-width: 47.99rem) {
      .price-pdf__item {
        grid-template-columns: minmax(0, 1fr);
      }
    }
  `,
})
export class PriceListPanel {
  private readonly api = inject(AdminApiService);
  private readonly i18n = inject(TranslocoService);

  /** The loaded rows changed: the page refreshes its status card. */
  readonly changed = output<void>();

  readonly lists = signal<readonly PriceList[]>([]);
  readonly loaded = signal(false);
  readonly busy = signal(false);
  readonly confirm = signal<string | null>(null);
  readonly notice = signal<{ ok: boolean; text: string } | null>(null);

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.lists.set(await this.api.priceLists());
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    } finally {
      this.loaded.set(true);
    }
  }

  async upload(event: Event): Promise<void> {
    const input = event.target as HTMLInputElement;
    const files = Array.from(input.files ?? []);
    input.value = '';
    if (!files.length) return;
    this.busy.set(true);
    this.notice.set(null);
    try {
      for (const file of files) this.lists.set(await this.api.uploadPriceList(file));
      const rows = this.lists().reduce((sum, list) => sum + list.rows, 0);
      this.notice.set({
        ok: true,
        text: this.i18n.translate('dashboard.agent.pdf.uploaded', {
          files: files.map((f) => f.name).join(', '),
          count: rows,
        }),
      });
      this.changed.emit();
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    } finally {
      this.busy.set(false);
    }
  }

  async remove(list: PriceList): Promise<void> {
    this.confirm.set(null);
    this.notice.set(null);
    try {
      await this.api.deletePriceList(list.listName);
      this.lists.set(await this.api.priceLists());
      this.changed.emit();
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    }
  }
}

function message(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    const body = error.error as { message?: string } | null;
    if (typeof body?.message === 'string') return body.message;
  }
  return 'Action impossible pour le moment.';
}
