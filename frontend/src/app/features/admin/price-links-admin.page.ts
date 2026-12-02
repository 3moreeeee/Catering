import { HttpErrorResponse } from '@angular/common/http';
import { isPlatformBrowser } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  OnDestroy,
  PLATFORM_ID,
  computed,
  inject,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslocoDirective } from '@jsverse/transloco';
import {
  AdminApiService,
  PriceBasis,
  PriceLinkDecision,
  PriceLinkItem,
  PriceLinksOverview,
  PriceRow,
} from '../../core/admin/admin-api.service';

type Filter = 'pending' | 'checked' | 'all';

/** What is open under one product: the line chooser or the price field. */
interface Editing {
  readonly productId: string;
  readonly mode: 'choose' | 'manual' | 'extra';
}

/**
 * "Prix des produits": each catalogue product paired once with its line of
 * the price-list PDF (or priced by hand, or on request), checked by an
 * administrator. A devis uses these checked prices and nothing else, so a
 * product never reaches a client with a guessed price.
 */
@Component({
  selector: 'fk-price-links-admin-page',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, TranslocoDirective],
  template: `
    <ng-container *transloco="let t; read: 'dashboard.prices'">
      @if (data(); as d) {
        <section class="account-card pl-head">
          <div class="pl-head__text">
            <h2 class="h4">{{ t('title') }}</h2>
            <p class="u-muted">{{ t('lead') }}</p>
          </div>
          <div class="pl-meter" [class.is-done]="d.counts.pending === 0">
            <strong class="u-nums">{{ d.counts.checked }} / {{ d.counts.total }}</strong>
            <span>{{ d.counts.pending === 0 ? t('allChecked') : t('checked') }}</span>
            <span class="pl-meter__bar"><span [style.width.%]="percent()"></span></span>
          </div>

          @if (d.priceRows === 0) {
            <p class="account-status is-error">{{ t('noPdf') }}</p>
          }
          @if (d.job.running) {
            <p class="pl-job" role="status">
              ⏳ {{ t('proposing', { done: d.job.done, total: d.job.total }) }}
            </p>
          }
          <div class="pl-head__actions">
            @if (d.counts.sureProposals > 0) {
              <button class="btn btn--primary" type="button" [disabled]="busy()" (click)="confirmSure()">
                ✓ {{ t('confirmSure', { count: d.counts.sureProposals }) }}
              </button>
            }
            <button class="btn btn--secondary" type="button" [disabled]="busy() || d.job.running" (click)="propose()">
              {{ t('propose') }}
            </button>
          </div>
          @if (notice(); as n) {
            <p class="account-status" [class.is-error]="!n.ok" [class.is-success]="n.ok" role="status">{{ n.text }}</p>
          }
        </section>

        <div class="pl-tools">
          <div class="pl-filters" role="tablist">
            <button type="button" role="tab" [attr.aria-selected]="filter() === 'pending'" (click)="filter.set('pending')">
              {{ t('toCheck') }} ({{ d.counts.pending }})
            </button>
            <button type="button" role="tab" [attr.aria-selected]="filter() === 'checked'" (click)="filter.set('checked')">
              {{ t('checkedTab') }} ({{ d.counts.checked }})
            </button>
            <button type="button" role="tab" [attr.aria-selected]="filter() === 'all'" (click)="filter.set('all')">
              {{ t('all') }} ({{ d.counts.total }})
            </button>
          </div>
          <input
            class="control pl-search"
            type="search"
            [attr.aria-label]="t('search')"
            [placeholder]="t('search')"
            [ngModel]="query()"
            (ngModelChange)="query.set($event)"
          />
        </div>

        @if (visible().length === 0) {
          <p class="admin-empty">{{ filter() === 'pending' ? t('nothingToCheck') : t('empty') }}</p>
        }

        <ul class="pl-list">
          @for (item of visible(); track item.productId) {
            <li class="pl-item" [attr.data-state]="item.state">
              <div class="pl-item__product">
                <strong>{{ item.name }}</strong>
                <small class="u-muted">
                  {{ item.categoryId }}
                  @if (item.packQuantity) {
                    · {{ t('soldByLots', { count: item.packQuantity }) }}
                  }
                </small>
              </div>

              <div class="pl-item__price">
                @switch (item.state) {
                  @case ('CONFIRMED') {
                    <span class="pl-badge is-ok">✓ {{ t('stateConfirmed') }}</span>
                    <span class="pl-line">{{ line(item.row) }}</span>
                  }
                  @case ('MANUAL') {
                    <span class="pl-badge is-ok">✓ {{ t('stateManual') }}</span>
                  }
                  @case ('ON_REQUEST') {
                    <span class="pl-badge is-ok">✓ {{ t('stateOnRequest') }}</span>
                  }
                  @default {
                    @if (item.note) {
                      <span class="pl-note">⚠️ {{ item.note }}</span>
                    }
                    @if (item.proposal) {
                      <span class="pl-badge" [class.is-sure]="item.proposalSource === 'SURE'" [class.is-ai]="item.proposalSource === 'AI'">
                        {{ item.proposalSource === 'SURE' ? t('sourceSure') : t('sourceAi') }}
                      </span>
                      <span class="pl-line">{{ line(item.proposal) }}</span>
                    } @else {
                      <span class="pl-badge is-none">{{ d.job.running ? t('waiting') : t('sourceNone') }}</span>
                    }
                  }
                }
                @for (extra of item.extraRows; track extra.key) {
                  <span class="pl-line">+ {{ line(extra) }}</span>
                }
                @if (item.price) {
                  <span class="pl-used u-nums">{{ item.price }}</span>
                }
                @if (item.catalogPrice !== null && item.state !== 'ON_REQUEST') {
                  <span class="pl-site u-nums" [class.is-gap]="item.priceGap">
                    {{ item.priceGap ? '⚠️ ' : '' }}{{ t('sitePrice', { price: money(item.catalogPrice) }) }}
                    @if (item.priceGap) {
                      — {{ t('gap') }}
                    }
                  </span>
                }
                @if (item.options.length > 1 && item.state !== 'MANUAL') {
                  <label class="pl-basis">
                    <span>{{ t('basis') }}</span>
                    <select class="control" [ngModel]="basisOf(item)" (ngModelChange)="chooseBasis(item, $event)">
                      @for (option of item.options; track option.basis) {
                        <option [ngValue]="option.basis">{{ t('basis_' + option.basis, { carton: carton(item) }) }} → {{ option.price }}</option>
                      }
                    </select>
                  </label>
                }
              </div>

              <div class="pl-item__actions">
                @if (item.state === 'PENDING' && item.proposal) {
                  <button class="btn btn--sm btn--primary" type="button" [disabled]="busy()" (click)="confirmProposal(item)">
                    ✓ {{ t('confirm') }}
                  </button>
                }
                @if (item.state === 'PENDING') {
                  <button class="btn btn--sm btn--secondary" type="button" (click)="open(item, 'choose')">
                    {{ item.proposal ? t('otherLine') : t('chooseLine') }}
                  </button>
                  <button class="btn btn--sm btn--ghost" type="button" (click)="open(item, 'manual')">{{ t('manual') }}</button>
                  <button class="btn btn--sm btn--ghost" type="button" [disabled]="busy()" (click)="decide(item, { action: 'ON_REQUEST' })">
                    {{ t('onRequest') }}
                  </button>
                } @else {
                  @if (item.state === 'CONFIRMED') {
                    <button class="btn btn--sm btn--ghost" type="button" (click)="open(item, 'extra')">+ {{ t('addLine') }}</button>
                  }
                  <button class="btn btn--sm btn--ghost" type="button" [disabled]="busy()" (click)="decide(item, { action: 'RESET' })">
                    {{ t('change') }}
                  </button>
                }
              </div>

              @if (editing()?.productId === item.productId) {
                <div class="pl-edit">
                  @if (editing()?.mode !== 'manual') {
                    <input
                      class="control"
                      type="search"
                      [attr.aria-label]="t('searchPdf')"
                      [placeholder]="t('searchPdf')"
                      [(ngModel)]="rowQuery"
                      (ngModelChange)="searchRows()"
                    />
                    <ul class="pl-rows">
                      @for (row of rows(); track row.key) {
                        <li>
                          <span>{{ line(row) }}</span>
                          <button class="btn btn--sm btn--secondary" type="button" [disabled]="busy()"
                                  (click)="pick(item, row)">
                            {{ t('pick') }}
                          </button>
                        </li>
                      } @empty {
                        <li class="u-muted">{{ t('noRow') }}</li>
                      }
                    </ul>
                  } @else {
                    <label class="field__label" [attr.for]="'manual-' + item.productId">{{ t('manualLabel') }}</label>
                    <div class="pl-manual">
                      <input
                        [id]="'manual-' + item.productId"
                        class="control"
                        inputmode="decimal"
                        placeholder="13,936"
                        [(ngModel)]="manualPrice"
                      />
                      <button class="btn btn--sm btn--primary" type="button" [disabled]="busy() || parse(manualPrice) === null"
                              (click)="decide(item, { action: 'MANUAL', price: parse(manualPrice)! })">
                        {{ t('save') }}
                      </button>
                    </div>
                    <small class="u-muted">{{ t('manualHint') }}</small>
                  }
                  <button class="btn btn--sm btn--ghost" type="button" (click)="editing.set(null)">{{ t('cancel') }}</button>
                </div>
              }
            </li>
          }
        </ul>
      } @else if (error()) {
        <p class="account-status is-error" role="alert">{{ error() }}</p>
      } @else {
        <p class="admin-empty">{{ t('loading') }}</p>
      }
    </ng-container>
  `,
  styles: `
    :host {
      display: grid;
      gap: var(--sp-4);
    }
    .pl-head {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      gap: var(--sp-4);
      align-items: start;
    }
    .pl-head__text,
    .pl-head > .account-status,
    .pl-job,
    .pl-head__actions {
      grid-column: 1 / -1;
    }
    .pl-head__text {
      grid-column: 1;
    }
    .pl-head h2,
    .pl-head p {
      margin: 0;
    }
    .pl-meter {
      display: grid;
      gap: 0.2rem;
      justify-items: end;
      min-width: 12rem;
      text-align: end;
    }
    .pl-meter strong {
      font-size: 1.75rem;
      line-height: 1;
      color: #b45309;
    }
    .pl-meter.is-done strong {
      color: #1f8a46;
    }
    .pl-meter__bar {
      display: block;
      width: 100%;
      height: 0.5rem;
      border-radius: 999px;
      background: var(--border-hairline);
      overflow: hidden;
    }
    .pl-meter__bar span {
      display: block;
      height: 100%;
      background: #1f8a46;
    }
    .pl-head__actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-3);
    }
    .pl-job {
      margin: 0;
      padding: var(--sp-2) var(--sp-3);
      border-radius: var(--r-sm);
      background: color-mix(in oklab, #f2b705 16%, transparent);
    }
    .pl-tools {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-3);
      align-items: center;
      justify-content: space-between;
    }
    .pl-filters {
      display: flex;
      gap: var(--sp-1);
      padding: 0.25rem;
      border-radius: 999px;
      background: var(--surface-muted, #eef3ef);
    }
    .pl-filters button {
      padding: 0.4rem 0.9rem;
      border: 0;
      border-radius: 999px;
      background: transparent;
      font: inherit;
      font-size: var(--fs-sm);
      cursor: pointer;
    }
    .pl-filters button[aria-selected='true'] {
      background: #fff;
      font-weight: 600;
      box-shadow: 0 1px 3px rgb(0 0 0 / 12%);
    }
    .pl-search {
      max-width: 20rem;
    }
    .pl-list {
      display: grid;
      gap: var(--sp-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .pl-item {
      display: grid;
      grid-template-columns: minmax(12rem, 1fr) minmax(0, 1.6fr) auto;
      gap: var(--sp-3);
      align-items: center;
      padding: var(--sp-3) var(--sp-4);
      border: 1px solid var(--border-hairline);
      border-inline-start: 4px solid #d97706;
      border-radius: var(--r-sm);
      background: var(--surface-page, #fff);
    }
    .pl-item:not([data-state='PENDING']) {
      border-inline-start-color: #1f8a46;
    }
    .pl-item__product,
    .pl-item__price {
      display: grid;
      gap: 0.2rem;
      min-width: 0;
    }
    .pl-item__price {
      font-size: var(--fs-sm);
    }
    .pl-item__actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-2);
      justify-content: end;
    }
    .pl-badge {
      justify-self: start;
      padding: 0.1rem 0.5rem;
      border-radius: 999px;
      background: #fde2e1;
      color: #b42318;
      font-size: var(--fs-xs);
      font-weight: 600;
    }
    .pl-badge.is-ok,
    .pl-badge.is-sure {
      background: #dcf3e4;
      color: #146c36;
    }
    .pl-badge.is-ai {
      background: #fdf0d3;
      color: #92400e;
    }
    .pl-line {
      color: var(--text-secondary);
    }
    .pl-used {
      font-weight: 600;
    }
    .pl-note {
      color: #b42318;
    }
    .pl-site {
      color: var(--text-secondary);
      font-size: var(--fs-xs);
    }
    .pl-site.is-gap {
      color: #b42318;
      font-weight: 600;
    }
    .pl-basis {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-2);
      align-items: center;
      font-size: var(--fs-xs);
    }
    .pl-basis .control {
      min-height: 2rem;
      padding-block: 0.15rem;
      font-size: var(--fs-xs);
    }
    .pl-edit {
      display: grid;
      grid-column: 1 / -1;
      gap: var(--sp-2);
      padding: var(--sp-3);
      border: 1px dashed var(--border-hairline);
      border-radius: var(--r-sm);
    }
    .pl-rows {
      display: grid;
      gap: var(--sp-1);
      max-height: 18rem;
      margin: 0;
      padding: 0;
      overflow: auto;
      list-style: none;
      font-size: var(--fs-sm);
    }
    .pl-rows li {
      display: flex;
      gap: var(--sp-3);
      align-items: center;
      justify-content: space-between;
      padding: var(--sp-1) var(--sp-2);
      border-bottom: 1px solid var(--border-hairline);
    }
    .pl-manual {
      display: flex;
      gap: var(--sp-2);
      max-width: 22rem;
    }
    @media (max-width: 63.99rem) {
      .pl-head,
      .pl-item {
        grid-template-columns: minmax(0, 1fr);
      }
      .pl-meter {
        justify-items: start;
        text-align: start;
      }
      .pl-item__actions {
        justify-content: start;
      }
    }
  `,
})
export class PriceLinksAdminPage implements OnDestroy {
  private readonly api = inject(AdminApiService);

  readonly data = signal<PriceLinksOverview | null>(null);
  readonly error = signal<string | null>(null);
  readonly busy = signal(false);
  readonly notice = signal<{ ok: boolean; text: string } | null>(null);
  readonly filter = signal<Filter>('pending');
  readonly query = signal('');
  readonly editing = signal<Editing | null>(null);
  readonly rows = signal<readonly PriceRow[]>([]);
  rowQuery = '';
  manualPrice = '';
  private poll: ReturnType<typeof setTimeout> | null = null;
  private searchTimer: ReturnType<typeof setTimeout> | null = null;

  readonly percent = computed(() => {
    const counts = this.data()?.counts;
    return counts && counts.total ? Math.round((counts.checked / counts.total) * 100) : 0;
  });

  readonly visible = computed(() => {
    const data = this.data();
    if (!data) return [];
    const words = normalise(this.query()).split(' ').filter(Boolean);
    return data.items.filter((item) => {
      if (this.filter() === 'pending' && item.state !== 'PENDING') return false;
      if (this.filter() === 'checked' && item.state === 'PENDING') return false;
      const text = normalise(`${item.name} ${item.proposal?.name ?? ''} ${item.row?.name ?? ''}`);
      return words.every((word) => text.includes(word));
    });
  });

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    void this.load();
  }

  ngOnDestroy(): void {
    if (this.poll) clearTimeout(this.poll);
    if (this.searchTimer) clearTimeout(this.searchTimer);
  }

  private async load(): Promise<void> {
    try {
      const data = await this.api.priceLinks();
      this.data.set(data);
      if (this.poll) clearTimeout(this.poll);
      // While the agent proposes, the page follows its progress.
      if (data.job.running) this.poll = setTimeout(() => void this.load(), 3000);
    } catch (error) {
      this.error.set(message(error));
    }
  }

  line(row: PriceRow | null): string {
    if (!row) return '';
    return `PDF p. ${row.page} : ${row.name} — ${row.priceText} TND HT${row.packaging ? ` (${row.packaging})` : ''}`;
  }

  open(item: PriceLinkItem, mode: 'choose' | 'manual' | 'extra'): void {
    this.editing.set({ productId: item.productId, mode });
    this.manualPrice = item.manualPrice ? String(item.manualPrice).replace('.', ',') : '';
    if (mode !== 'manual') {
      this.rowQuery = mode === 'extra' ? 'couvercle' : item.name;
      this.searchRows();
    }
  }

  searchRows(): void {
    if (this.searchTimer) clearTimeout(this.searchTimer);
    this.searchTimer = setTimeout(async () => {
      try {
        this.rows.set(await this.api.priceRows(this.rowQuery));
      } catch {
        this.rows.set([]);
      }
    }, 250);
  }

  /** The basis picked in the list for a product not yet confirmed. */
  private readonly chosenBasis = new Map<string, PriceBasis>();

  basisOf(item: PriceLinkItem): PriceBasis | null {
    return this.chosenBasis.get(item.productId) ?? item.basis;
  }

  carton(item: PriceLinkItem): number | string {
    return (item.row ?? item.proposal)?.carton ?? '?';
  }

  money(value: number): string {
    const [whole = '0', decimals = '000'] = value.toFixed(3).split('.');
    return `${whole.replace(/\B(?=(\d{3})+(?!\d))/g, ' ')},${decimals}`;
  }

  /** A confirmed product changes basis at once; a proposal keeps the choice for its confirmation. */
  async chooseBasis(item: PriceLinkItem, basis: PriceBasis): Promise<void> {
    this.chosenBasis.set(item.productId, basis);
    if (item.state === 'CONFIRMED' && item.row) {
      await this.decide(item, {
        action: 'CONFIRM_ROW',
        rowKey: item.row.key,
        extraKeys: item.extraRows.map((r) => r.key),
        basis,
      });
    }
  }

  async confirmProposal(item: PriceLinkItem): Promise<void> {
    if (item.proposal) {
      await this.decide(item, {
        action: 'CONFIRM_ROW',
        rowKey: item.proposal.key,
        basis: this.basisOf(item),
      });
    }
  }

  /** A line picked in the PDF: the product's line, or one more line (a lid) for a confirmed product. */
  async pick(item: PriceLinkItem, row: PriceRow): Promise<void> {
    if (this.editing()?.mode === 'extra' && item.row) {
      await this.decide(item, {
        action: 'CONFIRM_ROW',
        rowKey: item.row.key,
        extraKeys: [...item.extraRows.map((r) => r.key), row.key],
        basis: item.basis,
      });
      return;
    }
    await this.decide(item, { action: 'CONFIRM_ROW', rowKey: row.key });
  }

  async decide(item: PriceLinkItem, decision: PriceLinkDecision): Promise<void> {
    await this.act(async () => {
      const updated = await this.api.decidePriceLink(item.productId, decision);
      this.editing.set(null);
      this.replace(updated);
    });
  }

  async confirmSure(): Promise<void> {
    await this.act(async () => {
      const { confirmed } = await this.api.confirmSurePriceLinks();
      await this.load();
      this.notice.set({ ok: true, text: `${confirmed} correspondances sûres confirmées.` });
    });
  }

  async propose(): Promise<void> {
    await this.act(async () => {
      await this.api.proposePriceLinks('MISSING');
      await this.load();
    });
  }

  parse(value: string): number | null {
    const cleaned = value.replace(/[\s  ]/g, '').replace(',', '.');
    return /^\d+(\.\d{1,3})?$/.test(cleaned) && Number(cleaned) > 0 ? Number(cleaned) : null;
  }

  /** One product changed: the list and the counter follow without reloading everything. */
  private replace(updated: PriceLinkItem): void {
    const data = this.data();
    if (!data) return;
    const items = data.items.map((item) => (item.productId === updated.productId ? updated : item));
    const checked = items.filter((item) => item.state !== 'PENDING').length;
    const sure = items.filter(
      (item) => item.state === 'PENDING' && item.proposalSource === 'SURE' && item.proposal,
    ).length;
    this.data.set({
      ...data,
      items,
      counts: { total: items.length, checked, pending: items.length - checked, sureProposals: sure },
    });
  }

  private async act(work: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.notice.set(null);
    try {
      await work();
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    } finally {
      this.busy.set(false);
    }
  }
}

function normalise(value: string): string {
  return value
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

function message(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    const body = error.error as { message?: string } | null;
    if (typeof body?.message === 'string') return body.message;
    if (error.status === 401 || error.status === 403) return 'Votre session a expiré : reconnectez-vous.';
  }
  return 'Action impossible pour le moment.';
}
