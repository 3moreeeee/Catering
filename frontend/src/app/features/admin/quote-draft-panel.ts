import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  viewChild,
  OnDestroy,
  OnInit,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslocoDirective } from '@jsverse/transloco';
import { AdminApiService, QuoteDraft } from '../../core/admin/admin-api.service';
import { Quote } from '../../core/cart/cart.models';
import { QuoteDevisPanel } from './quote-devis-panel';

/**
 * The quote agent's answer to one demande de devis: the e-mail it wrote, for
 * the administrator to read, correct and send. Nothing reaches the client
 * before "Envoyer au client", which asks once more with the address.
 */
@Component({
  selector: 'fk-quote-draft-panel',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, TranslocoDirective, QuoteDevisPanel],
  template: `
    <ng-container *transloco="let t">
      <section class="draft" [attr.aria-labelledby]="'draft-title-' + quote().id">
        <header class="draft__head">
          <h3 class="draft__title" [id]="'draft-title-' + quote().id">
            {{ t('dashboard.draft.title') }}
          </h3>
          @if (draft(); as d) {
            <span class="admin-badge draft__status" [attr.data-draft]="d.status">{{
              t('dashboard.draft.status.' + d.status)
            }}</span>
          }
        </header>

        @if (loadError()) {
          <p class="account-status is-error" role="alert">{{ t('dashboard.loadError') }}</p>
        } @else if (draft(); as d) {
          @switch (d.status) {
            @case ('NONE') {
              <p class="draft__hint">{{ t('dashboard.draft.none') }}</p>
              <button class="btn btn--secondary btn--sm" type="button" [disabled]="busy()" (click)="regenerate()">
                {{ t('dashboard.draft.write') }}
              </button>
            }
            @case ('PENDING') {
              <p class="draft__hint" role="status">{{ t('dashboard.draft.pending') }}</p>
            }
            @default {
              @if (d.status === 'SENT') {
                <p class="account-status is-success" role="status">
                  {{ t('dashboard.draft.sentTo', { email: d.sentTo, date: (d.sentAt ?? '').slice(0, 10) }) }}
                </p>
              }
              @if (d.error) {
                <p class="draft__warning">{{ d.error }}</p>
              }

              <fk-quote-devis-panel
                [quote]="quote()"
                [version]="devisVersion()"
                (generated)="reload()"
                (staleChange)="devisStale.set($event)"
              />

              <h4 class="draft__step">{{ t('dashboard.draft.emailStep') }}</h4>
              <div class="field">
                <label class="field__label" [attr.for]="'subj-' + quote().id">{{
                  t('dashboard.draft.subject')
                }}</label>
                <input
                  [id]="'subj-' + quote().id"
                  class="control"
                  [(ngModel)]="subject"
                  [readonly]="d.status === 'SENT'"
                  maxlength="300"
                />
              </div>
              <div class="field">
                <label class="field__label" [attr.for]="'body-' + quote().id">{{
                  t('dashboard.draft.body')
                }}</label>
                <textarea
                  [id]="'body-' + quote().id"
                  class="control draft__body"
                  rows="18"
                  [(ngModel)]="body"
                  [readonly]="d.status === 'SENT'"
                ></textarea>
              </div>
              @if (d.pdfFile) {
                <p class="draft__attachment">📎 {{ t('dashboard.draft.attached', { file: d.pdfFile }) }}</p>
              } @else if (d.status !== 'SENT') {
                <p class="draft__hint">{{ t('dashboard.draft.noPdf') }}</p>
              }
              @if (devisStale() && d.status !== 'SENT') {
                <p class="draft__warning" role="status">{{ t('dashboard.draft.stalePdf') }}</p>
              }

              @if (actionError()) {
                <p class="account-status is-error" role="alert">{{ actionError() }}</p>
              }
              @if (saved()) {
                <p class="account-status is-success" role="status">{{ t('dashboard.draft.saved') }}</p>
              }

              @if (d.status !== 'SENT') {
                @if (confirming()) {
                  <div class="draft__confirm" role="alert">
                    <p>{{ t('dashboard.draft.confirm', { email: quote().contactEmail }) }}</p>
                    @if (d.pdfFile) {
                      <p class="draft__attachment">📎 {{ t('dashboard.draft.attached', { file: d.pdfFile }) }}</p>
                    }
                    @if (devisStale()) {
                      <p>{{ t('dashboard.draft.refreshOnSend') }}</p>
                    }
                    <div class="draft__actions">
                      <button class="btn btn--primary" type="button" [disabled]="busy() || !valid()" (click)="send()">
                        {{ busy() ? t('dashboard.draft.sending') : t('dashboard.draft.confirmSend') }}
                      </button>
                      <button class="btn btn--secondary" type="button" [disabled]="busy()" (click)="confirming.set(false)">
                        {{ t('common.cancel') }}
                      </button>
                    </div>
                  </div>
                } @else {
                  <div class="draft__actions">
                    <button class="btn btn--primary" type="button" [disabled]="busy() || !valid()" (click)="confirming.set(true)">
                      {{ t('dashboard.draft.send') }}
                    </button>
                    <button class="btn btn--secondary" type="button" [disabled]="busy() || !valid()" (click)="save()">
                      {{ t('dashboard.draft.save') }}
                    </button>
                    <button class="btn btn--ghost" type="button" [disabled]="busy()" (click)="regenerate()">
                      {{ busy() ? t('dashboard.draft.writing') : t('dashboard.draft.regenerate') }}
                    </button>
                  </div>
                }
              }
            }
          }
        } @else {
          <p class="draft__hint">{{ t('common.loading') }}</p>
        }
      </section>
    </ng-container>
  `,
  styles: `
    .draft {
      display: grid;
      gap: var(--sp-4);
      margin-block-start: var(--sp-6);
      padding: var(--sp-5);
      border: 1px solid var(--border-hairline);
      border-radius: var(--r-md);
      background: var(--surface-page, #fff);
    }
    .draft__head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--sp-3);
    }
    .draft__title {
      margin: 0;
      font-size: var(--fs-lg);
    }
    .draft__hint {
      margin: 0;
      color: var(--text-secondary);
    }
    .draft__warning {
      margin: 0;
      padding: var(--sp-2) var(--sp-3);
      border-radius: var(--r-sm);
      background: color-mix(in oklab, #f2b705 16%, transparent);
      font-size: var(--fs-sm);
    }
    .draft__body {
      font-family: var(--font-body);
      line-height: 1.55;
      resize: vertical;
    }
    .draft__step {
      margin: var(--sp-2) 0 0;
      font-size: var(--fs-md, 1.05rem);
    }
    .draft__attachment {
      margin: 0;
      font-size: var(--fs-sm);
      font-weight: var(--fw-semibold);
    }
    .draft__actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-3);
    }
    .draft__confirm {
      display: grid;
      gap: var(--sp-3);
      padding: var(--sp-4);
      border-radius: var(--r-sm);
      background: color-mix(in oklab, var(--c-teal-900) 8%, transparent);
    }
    .draft__confirm p {
      margin: 0;
      font-weight: var(--fw-semibold);
    }
  `,
})
export class QuoteDraftPanel implements OnInit, OnDestroy {
  private readonly api = inject(AdminApiService);

  readonly quote = input.required<Quote>();
  /** The demande changed (sent, re-priced): the list refreshes its row. */
  readonly changed = output<void>();

  readonly draft = signal<QuoteDraft | null>(null);
  readonly loadError = signal(false);
  readonly actionError = signal<string | null>(null);
  readonly busy = signal(false);
  readonly saved = signal(false);
  readonly confirming = signal(false);
  /** The devis table was changed after its PDF: sending waits for a new PDF. */
  readonly devisStale = signal(false);
  /** Bumped when the agent re-prices the demande, so the devis table reloads. */
  readonly devisVersion = signal(0);
  private readonly devisPanel = viewChild(QuoteDevisPanel);

  subject = '';
  body = '';
  private poll: ReturnType<typeof setTimeout> | null = null;
  private polls = 0;

  /** Both parts are needed to save or send; the server refuses an empty one too. */
  valid(): boolean {
    return this.subject.trim().length > 0 && this.body.trim().length > 0;
  }

  ngOnInit(): void {
    void this.load();
  }

  ngOnDestroy(): void {
    if (this.poll) clearTimeout(this.poll);
  }

  private async load(): Promise<void> {
    try {
      this.show(await this.api.quoteDraft(this.quote().id));
    } catch {
      this.loadError.set(true);
    }
  }

  /** Takes a draft from the server; while the agent writes, asks again every few seconds. */
  private show(draft: QuoteDraft): void {
    this.draft.set(draft);
    this.subject = draft.subject ?? '';
    this.body = draft.body ?? '';
    if (draft.status === 'PENDING' && this.polls++ < 40) {
      this.poll = setTimeout(() => void this.load(), 3000);
    }
  }

  /** A devis PDF was generated: the server rewrote the e-mail around it. */
  async reload(): Promise<void> {
    await this.load();
    this.changed.emit();
  }

  async regenerate(): Promise<void> {
    await this.act(async () => {
      this.show(await this.api.regenerateQuoteDraft(this.quote().id));
      this.devisVersion.update((n) => n + 1);
      this.changed.emit();
    });
  }

  async save(): Promise<void> {
    await this.act(async () => {
      this.show(await this.api.saveQuoteDraft(this.quote().id, this.subject, this.body));
      this.saved.set(true);
    });
  }

  async send(): Promise<void> {
    // The e-mail as the administrator left it, even if the PDF is refreshed first.
    const subject = this.subject;
    const body = this.body;
    await this.act(async () => {
      if (this.devisStale()) {
        const panel = this.devisPanel();
        if (!panel || !(await panel.generate(false))) {
          throw new Error('Le devis contient une erreur : corrigez-la dans le tableau ci-dessus, puis réessayez.');
        }
      }
      this.show(await this.api.sendQuoteDraft(this.quote().id, subject, body));
      this.confirming.set(false);
      this.changed.emit();
    });
  }

  private async act(work: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.actionError.set(null);
    this.saved.set(false);
    try {
      await work();
    } catch (error) {
      const message =
        error instanceof HttpErrorResponse && typeof error.error?.message === 'string'
          ? error.error.message
          : error instanceof HttpErrorResponse && (error.status === 401 || error.status === 403)
            ? 'Votre session a expiré : reconnectez-vous (Mon compte), puis réessayez.'
            : error instanceof HttpErrorResponse && error.status === 0
              ? "Le serveur ne répond pas : vérifiez qu'il est bien démarré, puis réessayez."
              : error instanceof Error && !(error instanceof HttpErrorResponse)
                ? error.message
                : 'Action impossible pour le moment.';
      this.actionError.set(message);
    } finally {
      this.busy.set(false);
    }
  }
}
