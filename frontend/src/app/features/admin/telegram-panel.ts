import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe, isPlatformBrowser } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnDestroy, PLATFORM_ID, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslocoDirective } from '@jsverse/transloco';
import { AdminApiService, TelegramLinkCode, TelegramStatus } from '../../core/admin/admin-api.service';

/**
 * "Alertes Telegram": the bot that brings each demande, its e-mail and its
 * PDF to the administrators' phones, where they send or change the devis.
 * The bot's token is typed once and kept encrypted; each phone is linked
 * with a one-time code.
 */
@Component({
  selector: 'fk-telegram-panel',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, TranslocoDirective, DatePipe],
  template: `
    <section class="account-card tg" *transloco="let t; read: 'dashboard.agent.telegram'">
      <div>
        <h2 class="h4">{{ t('title') }}</h2>
        <p class="u-muted">{{ t('lead') }}</p>
      </div>

      @if (status(); as s) {
        @if (!s.configured) {
          <ol class="tg__steps">
            <li>
              {{ t('step1') }}
              <a href="https://t.me/BotFather" target="_blank" rel="noopener">&#64;BotFather</a>
              {{ t('step1b') }}
            </li>
            <li>{{ t('step2') }}</li>
          </ol>
          <form class="tg__token" (ngSubmit)="saveToken()">
            <div class="field">
              <label class="field__label" for="tg-token">{{ t('token') }}</label>
              <input
                id="tg-token"
                class="control"
                type="password"
                name="token"
                autocomplete="off"
                placeholder="123456789:AAH…"
                [(ngModel)]="token"
              />
            </div>
            <button class="btn btn--primary" type="submit" [disabled]="busy() || token.trim().length < 20">
              {{ busy() ? t('checking') : t('save') }}
            </button>
          </form>
        } @else {
          <div class="tg__bot">
            <span>
              🤖 <strong>&#64;{{ s.botUsername }}</strong>
              <small class="u-muted">· {{ s.mode === 'webhook' ? t('modeWebhook') : t('modePolling') }}</small>
            </span>
            @if (confirmRemove()) {
              <span class="tg__confirm">
                {{ t('confirmRemove') }}
                <button class="btn btn--sm btn--secondary is-danger" type="button" (click)="remove()">{{ t('yes') }}</button>
                <button class="btn btn--sm btn--ghost" type="button" (click)="confirmRemove.set(false)">{{ t('no') }}</button>
              </span>
            } @else {
              <button class="btn btn--sm btn--ghost" type="button" (click)="confirmRemove.set(true)">
                {{ t('remove') }}
              </button>
            }
          </div>

          <div class="tg__phones">
            <h3 class="h5">{{ t('phones') }}</h3>
            @if (s.chats.length) {
              <ul class="tg__list">
                @for (chat of s.chats; track chat.chatId) {
                  <li class="tg__item">
                    <span>
                      📱 <strong>{{ chat.name }}</strong>
                      <small class="u-muted">· {{ t('linkedOn', { date: (chat.linkedAt | date: 'dd/MM/yyyy') }) }}</small>
                    </span>
                    <span class="tg__actions">
                      <button class="btn btn--sm btn--secondary" type="button" (click)="test(chat.chatId)">
                        {{ t('test') }}
                      </button>
                      <button class="btn btn--sm btn--ghost" type="button" (click)="unlink(chat.chatId)">
                        {{ t('unlink') }}
                      </button>
                    </span>
                  </li>
                }
              </ul>
            } @else {
              <p class="u-muted">{{ t('noPhone') }}</p>
            }

            @if (link(); as l) {
              <div class="tg__link" role="status">
                <p>{{ t('linkStep') }}</p>
                <a class="btn btn--primary" [href]="l.url" target="_blank" rel="noopener">{{ t('openTelegram') }}</a>
                <p class="u-muted">
                  {{ t('linkManual', { bot: '@' + s.botUsername }) }} <code>/start {{ l.code }}</code>
                  · {{ t('linkExpires') }}
                </p>
              </div>
            } @else {
              <div>
                <button class="btn btn--secondary" type="button" [disabled]="busy()" (click)="newLink()">
                  + {{ t('linkPhone') }}
                </button>
              </div>
            }
          </div>
        }
      }

      @if (notice(); as n) {
        <p class="account-status" [class.is-error]="!n.ok" [class.is-success]="n.ok" role="status">{{ n.text }}</p>
      }
    </section>
  `,
  styles: `
    .tg {
      display: grid;
      gap: var(--sp-4);
    }
    .tg h2,
    .tg h3,
    .tg p {
      margin: 0;
    }
    .tg__steps {
      display: grid;
      gap: var(--sp-2);
      margin: 0;
      padding-inline-start: 1.25rem;
    }
    .tg__token {
      display: grid;
      grid-template-columns: minmax(0, 26rem) auto;
      gap: var(--sp-3);
      align-items: end;
      justify-content: start;
    }
    .tg__bot,
    .tg__item {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-3);
      align-items: center;
      justify-content: space-between;
      padding: var(--sp-3) var(--sp-4);
      border: 1px solid var(--border-hairline);
      border-radius: var(--r-sm);
      background: var(--surface-page, #fff);
    }
    .tg__phones {
      display: grid;
      gap: var(--sp-3);
    }
    .tg__list {
      display: grid;
      gap: var(--sp-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .tg__actions,
    .tg__confirm {
      display: flex;
      flex-wrap: wrap;
      gap: var(--sp-2);
      align-items: center;
      font-size: var(--fs-sm);
    }
    .tg__link {
      display: grid;
      gap: var(--sp-3);
      justify-items: start;
      padding: var(--sp-4);
      border: 1px dashed #229ed9;
      border-radius: var(--r-sm);
      background: color-mix(in oklab, #229ed9 7%, transparent);
    }
    .tg__link code {
      padding: 0.1rem 0.35rem;
      border-radius: 4px;
      background: var(--surface-page, #fff);
      font-weight: 600;
    }
    .is-danger {
      border-color: #b42318;
      color: #b42318;
    }
    @media (max-width: 47.99rem) {
      .tg__token {
        grid-template-columns: minmax(0, 1fr);
      }
    }
  `,
})
export class TelegramPanel implements OnDestroy {
  private readonly api = inject(AdminApiService);

  readonly status = signal<TelegramStatus | null>(null);
  readonly link = signal<TelegramLinkCode | null>(null);
  readonly busy = signal(false);
  readonly confirmRemove = signal(false);
  readonly notice = signal<{ ok: boolean; text: string } | null>(null);
  token = '';
  private poll: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    void this.load();
  }

  ngOnDestroy(): void {
    if (this.poll) clearTimeout(this.poll);
  }

  private async load(): Promise<void> {
    try {
      this.status.set(await this.api.telegramStatus());
    } catch (error) {
      this.notice.set({ ok: false, text: message(error) });
    }
  }

  async saveToken(): Promise<void> {
    await this.act(async () => {
      this.status.set(await this.api.saveTelegramToken(this.token.trim()));
      this.token = '';
      this.notice.set({ ok: true, text: 'Bot enregistré. Reliez maintenant votre téléphone.' });
    });
  }

  async remove(): Promise<void> {
    this.confirmRemove.set(false);
    await this.act(async () => {
      await this.api.removeTelegram();
      this.link.set(null);
      await this.load();
    });
  }

  /** A one-time code; then the panel watches for the phone to appear. */
  async newLink(): Promise<void> {
    await this.act(async () => {
      this.link.set(await this.api.telegramLinkCode());
      this.watch(this.status()?.chats.length ?? 0, 0);
    });
  }

  private watch(known: number, rounds: number): void {
    if (this.poll) clearTimeout(this.poll);
    if (rounds > 100 || !this.link()) return;
    this.poll = setTimeout(async () => {
      try {
        const status = await this.api.telegramStatus();
        this.status.set(status);
        if (status.chats.length > known) {
          this.link.set(null);
          this.notice.set({ ok: true, text: 'Téléphone relié ✓ Les nouvelles demandes de devis y arriveront.' });
          return;
        }
      } catch {
        // Try again on the next round.
      }
      this.watch(known, rounds + 1);
    }, 3000);
  }

  async test(chatId: number): Promise<void> {
    await this.act(async () => {
      await this.api.testTelegram(chatId);
      this.notice.set({ ok: true, text: 'Message de test envoyé : regardez Telegram.' });
    });
  }

  async unlink(chatId: number): Promise<void> {
    await this.act(async () => {
      await this.api.unlinkTelegram(chatId);
      await this.load();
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

function message(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    const body = error.error as { message?: string; fields?: Record<string, string> } | null;
    if (body?.fields && Object.keys(body.fields).length) {
      return Object.values(body.fields).join(' · ');
    }
    if (typeof body?.message === 'string') return body.message;
  }
  return 'Action impossible pour le moment.';
}
