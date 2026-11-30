import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideZonelessChangeDetection, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { PRODUCTS } from '../../data/products.data';
import { AuthService } from '../auth/auth.service';
import { ProductPricePoint } from './cart.models';
import { CartService } from './cart.service';

/**
 * An account is optional: a visitor builds the panier in the browser, sends it
 * as a demande de devis, and on signing in finds it in their account.
 */
describe('CartService without an account', () => {
  const user = signal<{ id: string } | null>(null);
  const product = PRODUCTS[0]!;
  const point: ProductPricePoint = {
    sourceId: product.id,
    id: '11111111-1111-1111-1111-111111111111',
    slug: product.slug,
    price: null,
    originalPrice: null,
    offerActive: false,
    currency: null,
    stockQuantity: null,
    active: true,
  };

  beforeEach(() => {
    localStorage.clear();
    user.set(null);
    TestBed.configureTestingModule({
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: AuthService,
          useValue: {
            user,
            authenticated: () => user() !== null,
            ensureLoaded: () => Promise.resolve(user()),
          },
        },
      ],
    });
  });

  afterEach(() => TestBed.inject(HttpTestingController).verify());

  it('keeps the lines in the browser and adds up a product chosen twice', async () => {
    const cart = TestBed.inject(CartService);
    await cart.addProduct(product, point, 2);
    await cart.addProduct(product, point, 3);

    expect(cart.isGuest()).toBe(true);
    expect(cart.itemCount()).toBe(1);
    expect(cart.cart()?.items[0]?.quantity).toBe(5);
    expect(cart.cart()?.items[0]?.productName).toEqual(product.name);
    expect(JSON.parse(localStorage.getItem('fk.panier.v1') ?? '[]')).toHaveLength(1);

    await cart.updateQuantity(point.id, 1);
    expect(cart.totalQuantity()).toBe(1);
    await cart.removeItem(point.id);
    expect(cart.isEmpty()).toBe(true);
    expect(localStorage.getItem('fk.panier.v1')).toBeNull();
  });

  it('sends ids and quantities only, then empties the browser panier', async () => {
    const cart = TestBed.inject(CartService);
    await cart.addProduct(product, point, 4);

    const sent = cart.submitGuest({
      contactName: 'Salma',
      contactEmail: 'salma@clinique.tn',
      contactPhone: '71 000 000',
    });
    const request = TestBed.inject(HttpTestingController).expectOne((r) =>
      r.url.endsWith('/quotes/guest'),
    );
    expect(request.request.method).toBe('POST');
    expect(request.request.withCredentials).toBe(false);
    expect(request.request.body).toEqual({
      contactName: 'Salma',
      contactEmail: 'salma@clinique.tn',
      contactPhone: '71 000 000',
      items: [{ productId: point.id, quantity: 4, formatValue: null }],
    });
    request.flush({ reference: 'DEV-2026-0001' });

    expect((await sent).reference).toBe('DEV-2026-0001');
    expect(cart.isEmpty()).toBe(true);
  });

  it('moves the browser panier into the account on signing in', async () => {
    const cart = TestBed.inject(CartService);
    await cart.addProduct(product, point, 2);

    user.set({ id: 'buyer' });
    const loaded = cart.refresh();
    const http = TestBed.inject(HttpTestingController);
    await Promise.resolve();
    const add = http.expectOne((r) => r.url.endsWith('/cart/items'));
    expect(add.request.body).toEqual({ productId: point.id, quantity: 2, formatValue: null });
    add.flush({});
    await new Promise((resolve) => setTimeout(resolve));
    // Loaded once by this call and once by the sign-in effect; the panier is
    // moved only once.
    const loads = http.match((r) => r.url.endsWith('/cart') && r.method === 'GET');
    expect(loads.length).toBeGreaterThan(0);
    loads.forEach((r) =>
      r.flush({
        id: 'server',
        status: 'OPEN',
        items: [],
        itemCount: 1,
        totalQuantity: 2,
        total: 0,
        currency: 'TND',
        hasUnpricedItems: true,
        updatedAt: '',
      }),
    );
    await loaded;

    expect(cart.isGuest()).toBe(false);
    expect(cart.cart()?.id).toBe('server');
    expect(localStorage.getItem('fk.panier.v1')).toBeNull();
    http.expectNone((r) => r.url.endsWith('/cart/items'));
  });
});
