import { HttpErrorResponse } from '@angular/common/http';
import { isPlatformBrowser } from '@angular/common';
import { ChangeDetectionStrategy, Component, PLATFORM_ID, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslocoDirective } from '@jsverse/transloco';
import {
  AdminApiService,
  QuoteAgentSettings,
  QuoteAgentStatus,
} from '../../core/admin/admin-api.service';
import { MailAccountsPanel } from './mail-accounts-panel';
import { PriceListPanel } from './price-list-panel';
import { TelegramPanel } from './telegram-panel';

type Editable = {
  -readonly [K in keyof QuoteAgentSettings]: QuoteAgentSettings[K];
};

/**
 * "Agent devis": what the quote agent does with each demande. It prices the
 * lines from the price lists, writes the e-mail and warns the team; an
 * administrator then reads and sends it from "Demandes de devis". The AI key
 * stays on the server; the sending accounts are added here, their passwords
 * stored encrypted and never shown again.
 */
@Component({
  selector: 'fk-quote-agent-admin-page',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, TranslocoDirective, MailAccountsPanel, PriceListPanel, TelegramPanel],
  template: `
    <ng-container *transloco="let t">
      @if (error()) {
        <p class="account-status is-error" role="alert">{{ t('dashboard.loadError') }}</p>
      }

      @if (status(); as s) {
        <ul class="agent-checks" [attr.aria-label]="t('dashboard.agent.checks')">
          <li class="agent-check" [class.is-ok]="s.aiConfigured">
            <strong>{{ t('dashboard.agent.ai') }}</strong>
            <span>{{
              s.aiConfigured
                ? t('dashboard.agent.aiOn', { model: s.model })
                : t('dashboard.agent.aiOff')
            }}</span>
          </li>
          <li class="agent-check" [class.is-ok]="s.mailDelivers">
            <strong>{{ t('dashboard.agent.mail') }}</strong>
            <span>{{
              s.mailDelivers
                ? t('dashboard.agent.mailOn', { transport: transportName(s.mailTransport), from: s.mailFrom ?? '' })
                : t('dashboard.agent.mailOff')
            }}</span>
          </li>
          <li class="agent-check" [class.is-ok]="s.priceListRows > 0">
            <strong>{{ t('dashboard.agent.prices') }}</strong>
            <span>
              {{ t('dashboard.agent.pricesCount', { count: s.priceListRows }) }}
            </span>
          </li>
        </ul>
      }

      <fk-price-list-panel (changed)="refreshStatus()" />

      <fk-mail-accounts-panel (changed)="refreshStatus()" />

      <fk-telegram-panel />

      @if (form(); as f) {
        <form class="account-card agent-form" (ngSubmit)="save()">
          <h2 class="h4">{{ t('dashboard.agent.title') }}</h2>
          <p class="u-muted">{{ t('dashboard.agent.lead') }}</p>

          <label class="checkbox">
            <input type="checkbox" name="enabled" [(ngModel)]="f.enabled" />
            <span>{{ t('dashboard.agent.enabled') }}</span>
          </label>

          <div class="field">
            <label class="field__label" for="ag-notify">{{ t('dashboard.agent.notify') }}</label>
            <input id="ag-notify" class="control" name="notify" [(ngModel)]="f.notifyEmails" />
            <small class="field__hint">{{ t('dashboard.agent.notifyHint') }}</small>
          </div>

          <div class="agent-form__row">
            <div class="field">
              <label class="field__label" for="ag-sender">{{ t('dashboard.agent.sender') }}</label>
              <input id="ag-sender" class="control" name="sender" [(ngModel)]="f.senderName" maxlength="120" />
            </div>
            <div class="field">
              <label class="field__label" for="ag-reply">{{ t('dashboard.agent.replyTo') }}</label>
              <input id="ag-reply" class="control" type="email" name="reply" [(ngModel)]="f.replyTo" />
              <small class="field__hint">{{ t('dashboard.agent.replyToHint') }}</small>
            </div>
          </div>

          <div class="agent-form__row">
            <div class="field">
              <label class="field__label" for="ag-valid">{{ t('dashboard.agent.validity') }}</label>
              <input id="ag-valid" class="control" type="number" min="1" max="365" name="valid" [(ngModel)]="f.validityDays" />
            </div>
            <div class="field">
              <label class="field__label" for="ag-vat">{{ t('dashboard.agent.vat') }}</label>
              <input id="ag-vat" class="control" type="number" min="0" max="100" step="0.01" name="vat" [(ngModel)]="f.vatRate" />
            </div>
            <div class="field">
              <label class="field__label" for="ag-model">{{ t('dashboard.agent.model') }}</label>
              <input
                id="ag-model"
                class="control"
                name="model"
                [(ngModel)]="f.model"
                [placeholder]="status()?.model ?? ''"
              />
              <small class="field__hint">{{ t('dashboard.agent.modelHint') }}</small>
            </div>
          </div>

          <div class="field">
            <label class="field__label" for="ag-instructions">{{ t('dashboard.agent.instructions') }}</label>
            <textarea
              id="ag-instructions"
              class="control"
              rows="4"
              name="instructions"
              [(ngModel)]="f.instructions"
              [placeholder]="t('dashboard.agent.instructionsPlaceholder')"
            ></textarea>
          </div>

          <div class="field">
            <label class="field__label" for="ag-signature">{{ t('dashboard.agent.signature') }}</label>
            <textarea id="ag-signature" class="control" rows="4" name="signature" [(ngModel)]="f.signature"></textarea>
          </div>

          @if (saveError()) {
            <p class="account-status is-error" role="alert">{{ saveError() }}</p>
          }
          @if (saved()) {
            <p class="account-status is-success" role="status">{{ t('dashboard.agent.saved') }}</p>
          }
          <div>
            <button class="btn btn--primary" type="submit" [disabled]="saving()">
              {{ saving() ? t('admin.saving') : t('admin.save') }}
            </button>
          </div>
        </form>

      } @else if (!error()) {
        <p class="admin-empty">{{ t('common.loading') }}</p>
      }
    </ng-container>
  `,
  styles: `
    :host {
      display: grid;
      gap: var(--sp-5);
    }
    .agent-checks {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(14rem, 1fr));
      gap: var(--sp-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .agent-check {
      display: grid;
      gap: var(--sp-1);
      padding: var(--sp-4);
      border: 1px solid var(--border-hairline);
      border-inline-start: 4px solid #d97706;
      border-radius: var(--r-sm);
      background: var(--surface-page, #fff);
      font-size: var(--fs-sm);
    }
    .agent-check.is-ok {
      border-inline-start-color: var(--c-teal-800, #1f8a46);
    }
    .agent-form {
      display: grid;
      gap: var(--sp-4);
    }
    .agent-form h2,
    .agent-form p {
      margin: 0;
    }
    .agent-form__row {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(12rem, 1fr));
      gap: var(--sp-4);
    }
    .field__hint {
      color: var(--text-secondary);
      font-size: var(--fs-xs);
    }
  `,
})
export class QuoteAgentAdminPage {
  private readonly api = inject(AdminApiService);

  readonly form = signal<Editable | null>(null);
  readonly status = signal<QuoteAgentStatus | null>(null);
  readonly error = signal(false);
  readonly saving = signal(false);
  readonly saved = signal(false);
  readonly saveError = signal<string | null>(null);
  readonly transportName = transportName;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const [settings, status] = await Promise.all([this.api.agentSettings(), this.api.agentStatus()]);
      this.form.set({ ...settings });
      this.status.set(status);
    } catch {
      this.error.set(true);
    }
  }

  async save(): Promise<void> {
    const form = this.form();
    if (!form) return;
    this.saving.set(true);
    this.saved.set(false);
    this.saveError.set(null);
    try {
      // Only the editable fields: the server refuses unknown ones such as updatedAt.
      const payload: QuoteAgentSettings = {
        enabled: form.enabled,
        notifyEmails: form.notifyEmails,
        senderName: form.senderName,
        replyTo: form.replyTo?.trim() || null,
        signature: form.signature,
        instructions: form.instructions,
        validityDays: Number(form.validityDays),
        vatRate: Number(form.vatRate),
        model: form.model?.trim() || null,
      };
      this.form.set({ ...(await this.api.saveAgentSettings(payload)) });
      this.status.set(await this.api.agentStatus());
      this.saved.set(true);
    } catch (error) {
      this.saveError.set(message(error));
    } finally {
      this.saving.set(false);
    }
  }

  async refreshStatus(): Promise<void> {
    try {
      this.status.set(await this.api.agentStatus());
    } catch {
      // The card keeps its last state.
    }
  }

}

function transportName(transport: QuoteAgentStatus['mailTransport']): string {
  return transport === 'gmail' ? 'Gmail' : transport.toUpperCase();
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
