import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { isPlatformBrowser } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  PLATFORM_ID,
  computed,
  inject,
  signal,
} from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { TranslocoDirective, TranslocoService } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';
import { IDENTITY_API_URL } from '../../core/auth/identity-api.token';
import { SeoService } from '../../core/seo/seo.service';

interface ActionLine {
  readonly name: string;
  readonly formatValue: string | null;
  readonly quantity: number;
  readonly unitPrice: number | null;
  readonly lineTotal: number | null;
}

interface ActionView {
  readonly reference: string;
  readonly createdAt: string;
  readonly companyName: string | null;
  readonly taxId: string | null;
  readonly contactName: string | null;
  readonly contactEmail: string;
  readonly contactPhone: string | null;
  readonly deliveryCity: string | null;
  readonly message: string | null;
  readonly devis: {
    readonly lines: readonly ActionLine[];
    readonly vatRate: number;
    readonly totalHt: number;
    readonly grossHt?: number;
    readonly discountRate?: number;
    readonly discount?: number;
    readonly vat: number;
    readonly totalTtc: number;
    readonly hasUnpricedLines: boolean;
    readonly pdfFile: string | null;
  };
  readonly draftStatus: string;
  readonly subject: string | null;
  readonly body: string | null;
  readonly sentAt: string | null;
  readonly sentTo: string | null;
  readonly canSend: boolean;
  readonly blockedReason: string | null;
  readonly adminUrl: string;
}

type State = 'loading' | 'invalid' | 'ready' | 'confirm' | 'sending' | 'sent' | 'error';

/**
 * Where the "Envoyer au client" button of the team's e-mail lands. The link's
 * token is the only key: the page shows the demande, its prices and the
 * e-mail ready for the client, and a second, deliberate click sends it with
 * the PDF. Opening the page sends nothing, so a mail scanner that follows the
 * link cannot send a devis.
 */
@Component({
  selector: 'fk-devis-action-page',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoDirective],
  templateUrl: './devis-action.page.html',
  styleUrl: './devis-action.page.scss',
})
export class DevisActionPage {
  private readonly http = inject(HttpClient);
  private readonly apiUrl = inject(IDENTITY_API_URL);
  private readonly route = inject(ActivatedRoute);
  private readonly seo = inject(SeoService);
  private readonly transloco = inject(TranslocoService);

  private readonly token = this.route.snapshot.paramMap.get('token') ?? '';

  readonly state = signal<State>('loading');
  readonly view = signal<ActionView | null>(null);
  readonly error = signal('');
  readonly pdfUrl = `${this.apiUrl}/quotes/actions/${encodeURIComponent(this.token)}/pdf`;

  readonly client = computed(() => {
    const v = this.view();
    if (!v) return '';
    if (v.companyName) return v.contactName ? `${v.companyName} (${v.contactName})` : v.companyName;
    return v.contactName ?? v.contactEmail;
  });

  constructor() {
    queueMicrotask(() =>
      this.seo.apply({
        title: this.transloco.translate('devisAction.title'),
        description: this.transloco.translate('devisAction.title'),
        path: `devis/${this.token}`,
        noIndex: true,
      }),
    );
    // Only the browser asks: the server render would hold the client's data in its HTML.
    if (isPlatformBrowser(inject(PLATFORM_ID))) void this.load();
  }

  money(value: number | null | undefined): string {
    if (value === null || value === undefined) return '';
    return (
      new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 3, maximumFractionDigits: 3 }).format(
        value,
      ) + ' TND'
    );
  }

  rate(value: number): string {
    return new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 2 }).format(value);
  }

  askConfirm(): void {
    this.state.set('confirm');
  }

  cancel(): void {
    this.state.set('ready');
  }

  async send(): Promise<void> {
    this.state.set('sending');
    try {
      const view = await firstValueFrom(
        this.http.post<ActionView>(`${this.base()}/send`, {}),
      );
      this.view.set(view);
      this.state.set('sent');
    } catch (failure) {
      this.error.set(this.messageOf(failure));
      this.state.set('error');
      await this.load(false);
    }
  }

  private async load(resetState = true): Promise<void> {
    try {
      const view = await firstValueFrom(this.http.get<ActionView>(this.base()));
      this.view.set(view);
      if (resetState) this.state.set(view.draftStatus === 'SENT' ? 'sent' : 'ready');
    } catch (failure) {
      if (failure instanceof HttpErrorResponse && failure.status === 404) {
        this.state.set('invalid');
      } else if (resetState) {
        this.error.set(this.messageOf(failure));
        this.state.set('error');
      }
    }
  }

  private base(): string {
    return `${this.apiUrl}/quotes/actions/${encodeURIComponent(this.token)}`;
  }

  private messageOf(failure: unknown): string {
    if (failure instanceof HttpErrorResponse) {
      const body = failure.error as { message?: string } | null;
      if (body?.message) return body.message;
    }
    return this.transloco.translate('devisAction.genericError');
  }
}
