import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslocoDirective } from '@jsverse/transloco';
import { AdminApiService, Devis, DevisLine } from '../../core/admin/admin-api.service';
import { Quote } from '../../core/cart/cart.models';

/** A line as edited in the table: the price stays text until it is read. */
interface EditableLine {
  readonly line: DevisLine;
  name: string;
  quantity: number;
  price: string;
}

/**
 * The devis before it becomes a PDF: the administrator corrects the wording,
 * the quantities and the prices (an empty price stays "à confirmer"), sets
 * the VAT, the validity and a note, then generates the PDF that leaves
 * attached to the e-mail.
 */
@Component({
  selector: 'fk-quote-devis-panel',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, TranslocoDirective, DatePipe],
  template: `
    <section class="devis" *transloco="let t; read: 'dashboard.devis'">
      <header class="devis__head">
        <h4 class="devis__title">{{ t('title') }}</h4>
        @if (devis()?.pdfFile && !dirty()) {
          <span class="admin-badge" data-draft="READY">{{ t('ready') }}</span>
        }
      </header>

      @if (loadError()) {
        <p class="account-status is-error" role="alert">{{ loadError() }}</p>
      } @else if (devis(); as d) {
        <p class="devis__hint">{{ d.sent ? t('sentHint') : t('hint') }}</p>

        <div class="devis__scroll">
          <table class="devis__table">
            <thead>
              <tr>
                <th scope="col">{{ t('name') }}</th>
                <th scope="col" class="is-num">{{ t('quantity') }}</th>
                <th scope="col">{{ t('unit') }}</th>
                <th scope="col" class="is-num">{{ t('price') }}</th>
                <th scope="col" class="is-num">{{ t('total') }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of rows(); track row.line.id; let i = $index) {
                <tr>
                  <td>
                    <input
                      class="control devis__name"
                      [attr.aria-label]="t('name')"
                      [(ngModel)]="row.name"
                      (ngModelChange)="touch()"
                      [readonly]="d.sent"
                      maxlength="255"
                    />
                    @if (row.line.priceSource) {
                      <small class="devis__source">{{ row.line.priceSource }}</small>
                    }
                  </td>
                  <td class="is-num">
                    <input
                      class="control devis__qty"
                      type="number"
                      min="1"
                      [attr.aria-label]="t('quantity')"
                      [(ngModel)]="row.quantity"
                      (ngModelChange)="touch()"
                      [readonly]="d.sent"
                    />
                  </td>
                  <td class="devis__unit">{{ unit(row.line) }}</td>
                  <td class="is-num">
                    <input
                      class="control devis__price"
                      inputmode="decimal"
                      [attr.aria-label]="t('price')"
                      [placeholder]="t('toConfirm')"
                      [(ngModel)]="row.price"
                      (ngModelChange)="touch()"
                      [readonly]="d.sent"
                    />
                  </td>
                  <td class="is-num u-nums">
                    @if (lineTotal(row); as total) {
                      {{ money(total) }}
                    } @else {
                      <span class="u-muted">—</span>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>

        <div class="devis__bottom">
          <div class="devis__terms">
            <div class="field">
              <label class="field__label" [attr.for]="'vat-' + quote().id">{{ t('vat') }}</label>
              <input
                [id]="'vat-' + quote().id"
                class="control"
                type="number"
                min="0"
                max="100"
                step="0.01"
                [(ngModel)]="vatRate"
                (ngModelChange)="touch()"
                [readonly]="d.sent"
              />
            </div>
            <div class="field">
              <label class="field__label" [attr.for]="'validity-' + quote().id">{{ t('validity') }}</label>
              <input
                [id]="'validity-' + quote().id"
                class="control"
                type="number"
                min="1"
                max="365"
                [(ngModel)]="validityDays"
                (ngModelChange)="touch()"
                [readonly]="d.sent"
              />
            </div>
            <div class="field devis__discount">
              <label class="field__label" [attr.for]="'discount-' + quote().id">{{ t('discount') }}</label>
              <div class="devis__discount-row">
                <input
                  [id]="'discount-' + quote().id"
                  class="control"
                  type="number"
                  min="0"
                  max="90"
                  step="0.5"
                  [(ngModel)]="discountRate"
                  (ngModelChange)="touch()"
                  [readonly]="d.sent"
                />
                @if (!d.sent) {
                  <div class="devis__chips" role="group" [attr.aria-label]="t('discountQuick')">
                    @for (rate of quickRates; track rate) {
                      <button
                        type="button"
                        class="devis__chip"
                        [class.is-active]="+discountRate === rate"
                        [attr.aria-pressed]="+discountRate === rate"
                        (click)="setDiscount(rate)"
                      >
                        {{ rate === 0 ? t('noDiscount') : rate + ' %' }}
                      </button>
                    }
                  </div>
                }
              </div>
              <small class="field__hint">{{ t('discountHint') }}</small>
            </div>
            <div class="field devis__notes">
              <label class="field__label" [attr.for]="'notes-' + quote().id">{{ t('notes') }}</label>
              <textarea
                [id]="'notes-' + quote().id"
                class="control"
                rows="2"
                maxlength="2000"
                [placeholder]="t('notesPlaceholder')"
                [(ngModel)]="notes"
                (ngModelChange)="touch()"
                [readonly]="d.sent"
              ></textarea>
            </div>
          </div>

          <dl class="devis__totals u-nums">
            @if (totals().discount > 0) {
              <div><dt>{{ t('totalGross') }}</dt><dd>{{ money(totals().brut) }}</dd></div>
              <div class="is-discount">
                <dt>{{ t('discountAmount', { rate: discountRate }) }}</dt>
                <dd>- {{ money(totals().discount) }}</dd>
              </div>
              <div><dt>{{ t('totalNet') }}</dt><dd>{{ money(totals().net) }}</dd></div>
            } @else {
              <div><dt>{{ t('totalHt') }}</dt><dd>{{ money(totals().net) }}</dd></div>
            }
            <div><dt>{{ t('vatAmount', { rate: vatRate }) }}</dt><dd>{{ money(totals().vat) }}</dd></div>
            <div class="is-grand"><dt>{{ t('totalTtc') }}</dt><dd>{{ money(totals().ttc) }} TND</dd></div>
            @if (totals().missing) {
              <p class="devis__missing">{{ t('missing') }}</p>
            }
          </dl>
        </div>

        @if (actionError()) {
          <p class="account-status is-error" role="alert">{{ actionError() }}</p>
        }
        @if (invalid()) {
          <p class="account-status is-error" role="alert">{{ invalid() }}</p>
        }
        @if (dirty() && d.pdfFile) {
          <p class="devis__warning" role="status">{{ t('stale') }}</p>
        }
        @if (d.pdfFile) {
          <p class="devis__file">
            📎 <strong>{{ d.pdfFile }}</strong>
            <span class="u-muted">· {{ t('generatedAt', { date: (d.pdfGeneratedAt | date: 'dd/MM/yyyy HH:mm') }) }}</span>
          </p>
        }

        <div class="devis__actions">
          @if (!d.sent) {
            <button class="btn btn--primary" type="button" [disabled]="busy() || !!invalid()" (click)="generate()">
              {{ busy() ? t('generating') : d.pdfFile ? t('regenerate') : t('generate') }}
            </button>
          }
          @if (d.pdfFile) {
            <button class="btn btn--secondary" type="button" [disabled]="opening()" (click)="open()">
              {{ t('open') }}
            </button>
          }
        </div>
      } @else {
        <p class="devis__hint">{{ t('loading') }}</p>
      }
    </section>
  `,
  styles: `
    .devis {
      display: grid;
      gap: var(--sp-3);
      padding: var(--sp-4);
      border: 1px solid var(--border-hairline);
      border-radius: var(--r-sm);
      background: color-mix(in oklab, var(--c-teal-900, #134e2c) 3%, transparent);
    }
    .devis__head {
      display: flex;
      gap: var(--sp-3);
      align-items: center;
      justify-content: space-between;
    }
    .devis__title {
      margin: 0;
      font-size: var(--fs-md, 1.05rem);
    }
    .devis__hint {
      margin: 0;
      color: var(--text-secondary);
      font-size: var(--fs-sm);
    }
    .devis__scroll {
      overflow-x: auto;
    }
    .devis__table {
      width: 100%;
      min-width: 40rem;
      border-collapse: collapse;
      font-size: var(--fs-sm);
    }
    .devis__table th {
      padding: var(--sp-2);
      background: #1f8a46;
      color: #fff;
      font-weight: 600;
      text-align: start;
    }
    .devis__table td {
      padding: var(--sp-2);
      border-bottom: 1px solid var(--border-hairline);
      vertical-align: top;
    }
    .devis__table .is-num {
      text-align: end;
    }
    .devis__table .control {
      min-height: 2.25rem;
      padding-block: 0.3rem;
    }
    .devis__name {
      width: 100%;
    }
    .devis__qty {
      width: 5rem;
      text-align: end;
    }
    .devis__price {
      width: 7.5rem;
      text-align: end;
    }
    .devis__unit {
      color: var(--text-secondary);
      white-space: nowrap;
    }
    .devis__source {
      display: block;
      margin-top: 0.2rem;
      color: var(--text-secondary);
      font-size: var(--fs-xs);
    }
    .devis__bottom {
      display: grid;
      grid-template-columns: minmax(0, 1fr) minmax(14rem, 18rem);
      gap: var(--sp-5);
      align-items: start;
    }
    .devis__terms {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 9rem));
      gap: var(--sp-3);
    }
    .devis__notes,
    .devis__discount {
      grid-column: 1 / -1;
    }
    .devis__discount-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--sp-2);
    }
    .devis__discount-row .control {
      inline-size: 6rem;
    }
    .devis__chips {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-1);
    }
    .devis__chip {
      padding: 0.3rem 0.7rem;
      border: 1px solid var(--border-hairline);
      border-radius: 999px;
      background: var(--surface-card);
      color: var(--text-primary);
      font: inherit;
      font-size: var(--fs-sm);
      cursor: pointer;
    }
    .devis__chip:hover,
    .devis__chip.is-active {
      border-color: var(--c-success);
      color: var(--c-success);
    }
    .devis__chip.is-active {
      background: var(--c-food-100);
      font-weight: 600;
    }
    .devis__totals .is-discount dt,
    .devis__totals .is-discount dd {
      color: var(--c-success);
      font-weight: 600;
    }
    .devis__totals {
      display: grid;
      gap: var(--sp-1);
      margin: 0;
    }
    .devis__totals div {
      display: flex;
      justify-content: space-between;
      gap: var(--sp-3);
      padding: var(--sp-1) var(--sp-2);
    }
    .devis__totals dt,
    .devis__totals dd {
      margin: 0;
    }
    .devis__totals .is-grand {
      border-radius: var(--r-sm);
      background: #1f8a46;
      color: #fff;
      font-weight: 700;
    }
    .devis__missing {
      margin: 0;
      color: var(--text-secondary);
      font-size: var(--fs-xs);
      text-align: end;
    }
    .devis__warning {
      margin: 0;
      padding: var(--sp-2) var(--sp-3);
      border-radius: var(--r-sm);
      background: color-mix(in oklab, #f2b705 18%, transparent);
      font-size: var(--fs-sm);
    }
    .devis__file {
      margin: 0;
      font-size: var(--fs-sm);
    }
    .devis__actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-3);
    }
    @media (max-width: 47.99rem) {
      .devis__bottom {
        grid-template-columns: minmax(0, 1fr);
      }
    }
  `,
})
export class QuoteDevisPanel {
  private readonly api = inject(AdminApiService);

  readonly quote = input.required<Quote>();
  /** Bumped by the parent when the agent re-prices the demande: the table reloads. */
  readonly version = input(0);
  /** A PDF was generated: the e-mail was rewritten around it. */
  readonly generated = output<void>();
  /** True while the table differs from the generated PDF. */
  readonly staleChange = output<boolean>();

  readonly devis = signal<Devis | null>(null);
  readonly rows = signal<EditableLine[]>([]);
  readonly loadError = signal<string | null>(null);
  readonly actionError = signal<string | null>(null);
  readonly busy = signal(false);
  readonly opening = signal(false);
  readonly dirty = signal(false);
  /** Bumped on every edit, so the totals follow the inputs. */
  private readonly edits = signal(0);

  vatRate = 19;
  validityDays = 15;
  notes = '';
  /** A discount on the whole devis, in %; the unit prices stay the price list's. */
  discountRate: number | string = 0;
  readonly quickRates = [0, 2, 3, 5, 10, 15, 20];

  readonly totals = computed(() => {
    this.edits();
    let net = 0;
    let missing = false;
    for (const row of this.rows()) {
      const total = this.lineTotal(row);
      if (total === null) missing = true;
      else net += total;
    }
    // As the server computes it: discount on the gross, VAT on what remains.
    const brut = Math.round(net * 1000) / 1000;
    const discount = Math.round(brut * this.discountPercent() * 10) / 1000;
    const after = Math.round((brut - discount) * 1000) / 1000;
    const rate = Number(this.vatRate) || 0;
    const vat = Math.round(after * rate * 10) / 1000;
    return { brut, discount, net: after, vat, ttc: Math.round((after + vat) * 1000) / 1000, missing };
  });

  readonly invalid = computed(() => {
    this.edits();
    const discount = Number(this.discountRate);
    if (!Number.isFinite(discount) || discount < 0 || discount > 90) {
      return 'La remise doit être entre 0 et 90 %.';
    }
    for (const row of this.rows()) {
      if (!row.name.trim()) return 'Chaque ligne doit avoir une désignation.';
      if (!Number.isInteger(Number(row.quantity)) || Number(row.quantity) < 1) {
        return `Quantité invalide pour « ${row.name} ».`;
      }
      if (row.price.trim() && parsePrice(row.price) === null) return `Prix invalide pour « ${row.name} ».`;
    }
    return null;
  });

  constructor() {
    effect(() => {
      this.version();
      const id = this.quote().id;
      untracked(() => void this.load(id));
    });
  }

  private async load(id: string): Promise<void> {
    try {
      this.show(await this.api.quoteDevis(id));
    } catch (error) {
      this.loadError.set(message(error));
    }
  }

  private show(devis: Devis): void {
    this.devis.set(devis);
    this.rows.set(
      devis.lines.map((line) => ({
        line,
        name: line.name,
        quantity: line.quantity,
        price: line.unitPrice === null ? '' : formatPrice(line.unitPrice),
      })),
    );
    this.vatRate = devis.vatRate;
    this.validityDays = devis.validityDays;
    this.notes = devis.notes ?? '';
    this.discountRate = devis.discountRate ?? 0;
    this.setDirty(false);
    this.edits.update((n) => n + 1);
  }

  setDiscount(rate: number): void {
    this.discountRate = rate;
    this.touch();
  }

  private discountPercent(): number {
    const value = Number(this.discountRate);
    return Number.isFinite(value) && value > 0 ? Math.min(value, 90) : 0;
  }

  touch(): void {
    this.edits.update((n) => n + 1);
    if (this.devis()?.pdfFile) this.setDirty(true);
  }

  private setDirty(value: boolean): void {
    this.dirty.set(value);
    this.staleChange.emit(value);
  }

  lineTotal(row: EditableLine): number | null {
    const price = parsePrice(row.price);
    const quantity = Number(row.quantity);
    if (price === null || !quantity) return null;
    return Math.round(price * quantity * 1000) / 1000;
  }

  /** 1234.5 → "1 234,500", as on the PDF. */
  money(value: number): string {
    const [whole = '0', decimals = '000'] = value.toFixed(3).split('.');
    return `${whole.replace(/\B(?=(\d{3})+(?!\d))/g, ' ')},${decimals}`;
  }

  unit(line: DevisLine): string {
    if (line.packQuantity) return `lot de ${line.packQuantity} ${unitName(line.unitLabel, line.packQuantity)}`;
    return line.unitLabel ? unitName(line.unitLabel, 1) : 'unité';
  }

  /**
   * Saves the table and draws the PDF. With rewriteEmail false (just before
   * sending) the e-mail the administrator reviewed stays as it is.
   */
  async generate(rewriteEmail = true): Promise<boolean> {
    if (this.invalid()) {
      this.actionError.set(this.invalid());
      return false;
    }
    this.busy.set(true);
    this.actionError.set(null);
    try {
      const devis = await this.api.generateDevisPdf(this.quote().id, {
        lines: this.rows().map((row) => ({
          id: row.line.id,
          name: row.name.trim(),
          quantity: Number(row.quantity),
          unitPrice: parsePrice(row.price),
        })),
        vatRate: Number(this.vatRate),
        validityDays: Number(this.validityDays),
        notes: this.notes.trim() || null,
        discountRate: Math.round(this.discountPercent() * 100) / 100,
        rewriteEmail,
      });
      this.show(devis);
      if (rewriteEmail) this.generated.emit();
      return true;
    } catch (error) {
      this.actionError.set(message(error));
      return false;
    } finally {
      this.busy.set(false);
    }
  }

  /** Opens the PDF in a new tab; the tab is opened first so the browser does not block it. */
  async open(): Promise<void> {
    const tab = window.open('', '_blank');
    this.opening.set(true);
    try {
      const blob = await this.api.devisPdf(this.quote().id);
      const url = URL.createObjectURL(blob);
      if (tab) tab.location.href = url;
      else window.location.href = url;
      setTimeout(() => URL.revokeObjectURL(url), 60_000);
    } catch (error) {
      tab?.close();
      this.actionError.set(message(error));
    } finally {
      this.opening.set(false);
    }
  }
}

/** "3,900", "3.9" or "1 234,5" → 3.9; empty or unreadable → null. */
function parsePrice(value: string): number | null {
  const cleaned = value.replace(/[\s  ]/g, '').replace(',', '.');
  if (!cleaned) return null;
  if (!/^\d+(\.\d{1,3})?$/.test(cleaned)) return null;
  return Number(cleaned);
}

function formatPrice(value: number): string {
  return value.toFixed(3).replace('.', ',');
}

function unitName(code: string | null, count: number): string {
  const singular =
    code === null || code === 'piece' ? 'pièce' : code === 'boite' || code === 'can' ? 'boîte' : code;
  if (count <= 1) return singular;
  if (singular.endsWith('eau')) return `${singular}x`;
  return singular.endsWith('s') ? singular : `${singular}s`;
}

function message(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    const body = error.error as { message?: string; fields?: Record<string, string> } | null;
    if (body?.fields && Object.keys(body.fields).length) {
      return Object.entries(body.fields)
        .map(([field, text]) => `${field} : ${text}`)
        .join(' · ');
    }
    if (typeof body?.message === 'string') return body.message;
  }
  return 'Action impossible pour le moment.';
}
