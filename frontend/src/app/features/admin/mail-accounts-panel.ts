import { HttpErrorResponse } from '@angular/common/http';
import { isPlatformBrowser } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  PLATFORM_ID,
  computed,
  inject,
  output,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslocoDirective, TranslocoService } from '@jsverse/transloco';
import { AdminApiService, MailAccount } from '../../core/admin/admin-api.service';

interface AccountForm {
  id: string | null;
  email: string;
  password: string;
  host: string;
  port: number;
}

const GMAIL = 'smtp.gmail.com';
const MAX_ACCOUNTS = 5;

/**
 * "Comptes d'envoi": the mailboxes the devis can leave from. Up to five are
 * kept, one is ticked; its app password is typed once, stored encrypted on
 * the server and never shown again.
 */
@Component({
  selector: 'fk-mail-accounts-panel',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, TranslocoDirective],
  template: `
    <section class="account-card mail-accounts" *transloco="let t; read: 'dashboard.agent.accounts'">
      <h2 class="h4">{{ t('title') }}</h2>
      <p class="u-muted">{{ t('lead') }}</p>

      @if (accounts().length) {
        <div class="field mail-accounts__test-to">
          <label class="field__label" for="ma-test-to">{{ t('testTo') }}</label>
          <input
            id="ma-test-to"
            class="control"
            type="email"
            name="testTo"
            autocomplete="email"
            [(ngModel)]="testTo"
          />
        </div>

        <fieldset class="mail-accounts__list">
          <legend class="u-visually-hidden">{{ t('title') }}</legend>
          @for (account of accounts(); track account.id) {
            <div class="mail-account" [class.is-chosen]="chosen() === account.id">
              <label class="mail-account__pick">
                <input
                  type="radio"
                  name="activeAccount"
                  [value]="account.id"
                  [checked]="chosen() === account.id"
                  (change)="chosen.set(account.id)"
                  [attr.aria-label]="t('choose', { email: account.email })"
                />
                <span class="mail-account__email">{{ account.email }}</span>
                @if (account.active) {
                  <span class="admin-badge" data-draft="READY">{{ t('active') }}</span>
                }
              </label>

              <span class="mail-account__state">
                @if (!account.passwordReadable) {
                  <span class="is-bad">{{ t('unreadable') }}</span>
                } @else if (account.lastTestOk === true) {
                  <span class="is-good">✓ {{ t('testOk') }}</span>
                } @else if (account.lastTestOk === false) {
                  <span class="is-bad" [title]="account.lastTestError ?? ''">✗ {{ t('testFailed') }}</span>
                }
                @if (account.host !== gmail) {
                  <small class="u-muted">{{ account.host }}:{{ account.port }}</small>
                }
              </span>

              <span class="mail-account__actions">
                @if (confirmDelete() === account.id) {
                  <span>{{ t('confirmDelete') }}</span>
                  <button class="btn btn--sm btn--secondary is-danger" type="button" (click)="remove(account)">{{ t('yes') }}</button>
                  <button class="btn btn--sm btn--ghost" type="button" (click)="confirmDelete.set(null)">{{ t('no') }}</button>
                } @else {
                  <button
                    class="btn btn--sm btn--secondary"
                    type="button"
                    [disabled]="testing() === account.id"
                    (click)="test(account)"
                  >
                    {{ testing() === account.id ? t('testing') : t('test') }}
                  </button>
                  <button class="btn btn--sm btn--ghost" type="button" (click)="edit(account)">{{ t('edit') }}</button>
                  <button class="btn btn--sm btn--ghost" type="button" (click)="confirmDelete.set(account.id)">
                    {{ t('delete') }}
                  </button>
                }
              </span>
            </div>
          }
        </fieldset>

        <div class="mail-accounts__save">
          <button class="btn btn--primary" type="button" [disabled]="!choiceChanged() || busy()" (click)="saveChoice()">
            {{ t('saveChoice') }}
          </button>
        </div>
      } @else if (loaded()) {
        <p class="admin-empty">{{ t('empty') }}</p>
      }

      @if (notice(); as n) {
        <p class="account-status" [class.is-error]="!n.ok" [class.is-success]="n.ok" role="status">{{ n.text }}</p>
      }

      @if (form(); as f) {
        <form class="mail-accounts__form" (ngSubmit)="submit()">
          <h3 class="h5">{{ f.id ? t('editTitle', { email: editingEmail() }) : t('addTitle') }}</h3>
          <div class="mail-accounts__row">
            <div class="field">
              <label class="field__label" for="ma-email">{{ t('email') }}</label>
              <input
                id="ma-email"
                class="control"
                type="email"
                name="email"
                autocomplete="off"
                required
                [(ngModel)]="f.email"
              />
            </div>
            <div class="field">
              <label class="field__label" for="ma-password">{{ t('password') }}</label>
              <input
                id="ma-password"
                class="control"
                type="password"
                name="password"
                autocomplete="new-password"
                [required]="!f.id"
                [placeholder]="f.id ? t('passwordKeep') : 'xxxx xxxx xxxx xxxx'"
                [(ngModel)]="f.password"
              />
            </div>
          </div>
          <small class="field__hint">{{ t('passwordHint') }}</small>

          <details class="mail-accounts__server" [open]="f.host !== gmail">
            <summary>{{ t('server') }}</summary>
            <div class="mail-accounts__row">
              <div class="field">
                <label class="field__label" for="ma-host">{{ t('host') }}</label>
                <input id="ma-host" class="control" name="host" [(ngModel)]="f.host" />
              </div>
              <div class="field">
                <label class="field__label" for="ma-port">{{ t('port') }}</label>
                <input id="ma-port" class="control" type="number" min="1" max="65535" name="port" [(ngModel)]="f.port" />
              </div>
            </div>
          </details>

          @if (formError()) {
            <p class="account-status is-error" role="alert">{{ formError() }}</p>
          }
          <div class="mail-accounts__buttons">
            <button class="btn btn--primary" type="submit" [disabled]="busy() || !f.email.includes('@')">
              {{ busy() ? t('testing') : (f.id ? t('edit') : t('add')) }}
            </button>
            <button class="btn btn--ghost" type="button" (click)="form.set(null)">{{ t('cancel') }}</button>
          </div>
        </form>
      } @else if (accounts().length < max) {
        <div>
          <button class="btn btn--secondary" type="button" (click)="startAdd()">+ {{ t('add') }}</button>
        </div>
      } @else {
        <p class="u-muted">{{ t('max') }}</p>
      }
    </section>
  `,
  styles: `
    .mail-accounts {
      display: grid;
      gap: var(--sp-4);
    }
    .mail-accounts h2,
    .mail-accounts h3,
    .mail-accounts p {
      margin: 0;
    }
    .mail-accounts__test-to {
      max-width: 22rem;
    }
    .mail-accounts__list {
      display: grid;
      gap: var(--sp-2);
      margin: 0;
      padding: 0;
      border: 0;
    }
    .mail-account {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto auto;
      gap: var(--sp-3);
      align-items: center;
      padding: var(--sp-3) var(--sp-4);
      border: 1px solid var(--border-hairline);
      border-radius: var(--r-sm);
      background: var(--surface-page, #fff);
    }
    .mail-account.is-chosen {
      border-color: var(--c-teal-800, #1f8a46);
      box-shadow: inset 4px 0 0 var(--c-teal-800, #1f8a46);
    }
    .mail-account__pick {
      display: flex;
      gap: var(--sp-2);
      align-items: center;
      min-width: 0;
      cursor: pointer;
    }
    .mail-account__pick input {
      inline-size: 1.15rem;
      block-size: 1.15rem;
      accent-color: var(--c-teal-800, #1f8a46);
    }
    .mail-account__email {
      overflow: hidden;
      font-weight: 600;
      text-overflow: ellipsis;
    }
    .mail-account__state {
      display: grid;
      font-size: var(--fs-sm);
      text-align: end;
    }
    .is-good {
      color: var(--c-teal-800, #1f8a46);
    }
    .is-bad {
      color: #b42318;
    }
    .mail-account__actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-2);
      align-items: center;
      justify-content: end;
      font-size: var(--fs-sm);
    }
    .is-danger {
      border-color: #b42318;
      color: #b42318;
    }
    .mail-accounts__form {
      display: grid;
      gap: var(--sp-3);
      padding: var(--sp-4);
      border: 1px dashed var(--border-hairline);
      border-radius: var(--r-sm);
    }
    .mail-accounts__row {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(14rem, 1fr));
      gap: var(--sp-4);
    }
    .mail-accounts__server summary {
      cursor: pointer;
      font-size: var(--fs-sm);
    }
    .mail-accounts__server .mail-accounts__row {
      margin-top: var(--sp-3);
    }
    .mail-accounts__buttons {
      display: flex;
      gap: var(--sp-2);
    }
    .field__hint {
      color: var(--text-secondary);
      font-size: var(--fs-xs);
    }
    @media (max-width: 47.99rem) {
      .mail-account {
        grid-template-columns: minmax(0, 1fr);
      }
      .mail-account__state {
        text-align: start;
      }
      .mail-account__actions {
        justify-content: start;
      }
    }
  `,
})
export class MailAccountsPanel {
  private readonly api = inject(AdminApiService);
  private readonly i18n = inject(TranslocoService);

  /** The active account changed: the page refreshes its status card. */
  readonly changed = output<void>();

  readonly gmail = GMAIL;
  readonly max = MAX_ACCOUNTS;
  readonly accounts = signal<readonly MailAccount[]>([]);
  readonly loaded = signal(false);
  readonly chosen = signal<string | null>(null);
  readonly form = signal<AccountForm | null>(null);
  readonly formError = signal<string | null>(null);
  readonly busy = signal(false);
  readonly testing = signal<string | null>(null);
  readonly confirmDelete = signal<string | null>(null);
  readonly notice = signal<{ ok: boolean; text: string } | null>(null);
  testTo = '';

  readonly choiceChanged = computed(() => {
    const active = this.accounts().find((a) => a.active)?.id ?? null;
    return this.chosen() !== null && this.chosen() !== active;
  });
  readonly editingEmail = computed(
    () => this.accounts().find((a) => a.id === this.form()?.id)?.email ?? '',
  );

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.show(await this.api.mailAccounts());
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    } finally {
      this.loaded.set(true);
    }
  }

  private show(accounts: readonly MailAccount[]): void {
    this.accounts.set(accounts);
    this.chosen.set(accounts.find((a) => a.active)?.id ?? null);
  }

  startAdd(): void {
    this.formError.set(null);
    this.form.set({ id: null, email: '', password: '', host: GMAIL, port: 587 });
  }

  edit(account: MailAccount): void {
    this.formError.set(null);
    this.form.set({ id: account.id, email: account.email, password: '', host: account.host, port: account.port });
  }

  async submit(): Promise<void> {
    const f = this.form();
    if (!f) return;
    this.busy.set(true);
    this.formError.set(null);
    this.notice.set(null);
    const request = {
      email: f.email.trim(),
      password: f.password.trim() || null,
      host: f.host.trim() || null,
      port: Number(f.port) || null,
    };
    try {
      if (f.id) await this.api.updateMailAccount(f.id, request);
      else await this.api.addMailAccount(request);
      this.form.set(null);
      this.show(await this.api.mailAccounts());
      this.changed.emit();
    } catch (error) {
      this.formError.set(message(error));
    } finally {
      this.busy.set(false);
    }
  }

  async saveChoice(): Promise<void> {
    const id = this.chosen();
    if (!id) return;
    this.busy.set(true);
    this.notice.set(null);
    try {
      const accounts = await this.api.activateMailAccount(id);
      this.show(accounts);
      const email = accounts.find((a) => a.active)?.email ?? '';
      this.notice.set({ ok: true, text: this.text('choiceSaved', email) });
      this.changed.emit();
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    } finally {
      this.busy.set(false);
    }
  }

  async test(account: MailAccount): Promise<void> {
    const to = this.testTo.trim();
    if (!to.includes('@')) {
      this.notice.set({ ok: false, text: this.text('needTestTo') });
      document.getElementById('ma-test-to')?.focus();
      return;
    }
    this.testing.set(account.id);
    this.notice.set(null);
    try {
      await this.api.testMailAccount(account.id, to);
      this.notice.set({ ok: true, text: this.text('testSent', to, account.email) });
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    } finally {
      this.testing.set(null);
      this.show(await this.api.mailAccounts().catch(() => this.accounts()));
    }
  }

  async remove(account: MailAccount): Promise<void> {
    this.confirmDelete.set(null);
    this.notice.set(null);
    try {
      await this.api.deleteMailAccount(account.id);
      this.show(await this.api.mailAccounts());
      this.changed.emit();
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    }
  }

  private text(key: 'choiceSaved' | 'needTestTo' | 'testSent', email = '', from = ''): string {
    return this.i18n.translate(`dashboard.agent.accounts.${key}`, { email, from });
  }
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
