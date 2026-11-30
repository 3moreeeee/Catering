import { expect, test } from '@playwright/test';
import { SHOW_PRICES } from '../src/app/core/config/catalogue-display';

/**
 * Flow A from docs/02 — the primary revenue flow:
 * search or land → filter → product → enquiry, in four interactions or fewer.
 */
test.describe('catalogue discovery', () => {
  test('lists the full catalogue and reports a result count', async ({ page }) => {
    await page.goto('/fr/products');
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    // A number, not a literal: the catalogue grows when the reconciled import is
    // regenerated, and pinning the total here would mean editing the test each
    // time. What matters is that a count is reported at all.
    await expect(page.getByRole('status')).toContainText(/\d{2,}/);
  });

  test('publishes the complete dedicated MONIN range with local photography', async ({ page }) => {
    await page.goto('/fr/products/monin');

    await expect(page.getByRole('heading', { level: 1 })).toHaveText('MONIN');
    // 57 Vinto references, 3 withdrawn and 37 added from the MONIN price list.
    await expect(page.getByRole('status')).toContainText('91');

    const cards = page.locator('fk-product-card');
    await expect(cards.first()).toBeVisible();
    await expect(cards.first().locator('img')).toHaveAttribute('src', /\/img\/products\/monin\//);

    await cards.first().locator('.card__link').click();
    await expect(page).toHaveURL(/\/fr\/products\/monin\/monin-/);
    await expect(page.locator('.pdp__stage img').first()).toHaveAttribute(
      'src',
      /\/img\/products\/monin\//,
    );
  });

  test('narrows results by division and keeps the filter in the URL', async ({ page }) => {
    await page.goto('/fr/products');
    const count = async () =>
      Number((await page.getByRole('status').innerText()).match(/\d+/)?.[0] ?? '0');
    const total = await count();
    expect(total).toBeGreaterThan(0);
    await page
      .locator('.aisles')
      .getByRole('link', { name: /Hygiène/i })
      .click();

    await expect(page).toHaveURL(/\/fr\/products\/hygiene$/);
    // Filtering, done by the server, must reduce the result set below the
    // unfiltered total once the new page arrives.
    await expect.poll(async () => (await count()) > 0 && (await count()) < total).toBe(true);
  });

  test('switches division from the top products menu without leaving the catalogue', async ({
    page,
  }) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    await page.goto('/fr/products/food');

    await page.getByRole('button', { name: 'Catalogue', exact: true }).click();
    await page
      .locator('#fk-mega-menu .mega__hero')
      .filter({ hasText: /Hygiène/i })
      .click();

    await expect(page).toHaveURL(/\/fr\/products\/hygiene$/);
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(/Hygiène/i);
    await expect(page.getByRole('status')).toContainText(/\d+/);
    await expect(page).toHaveTitle(/hygiène/i);
  });

  test('switches division from the mobile products navigation', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto('/fr/products/food');

    await page.getByRole('button', { name: /Ouvrir le menu/i }).click();
    await page
      .locator('#fk-mobile-nav')
      .getByRole('link', { name: /^Hygiène/ })
      .first()
      .click();

    await expect(page).toHaveURL(/\/fr\/products\/hygiene$/);
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(/Hygiène/i);
    await expect(page.getByRole('status')).toContainText(/\d+/);
  });

  test('switches division with the aisle strip after entering from the top menu', async ({
    page,
  }) => {
    await page.goto('/fr/products/food');

    await page
      .locator('.aisles')
      .getByRole('link', { name: /Hygiène/i })
      .click();

    await expect(page).toHaveURL(/\/fr\/products\/hygiene$/);
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(/Hygiène/i);
    await expect(page.getByRole('status')).toContainText(/\d+/);
  });

  test('a filtered URL is shareable — it restores the same result set', async ({ page }) => {
    await page.goto('/fr/products?category=hygiene&sub=gloves');
    await expect(page.getByRole('status')).toContainText(/\d+/);
    // The chips reflect what the URL asked for.
    await expect(page.locator('.catalog__chips')).toBeVisible();
  });

  test('clear-all removes every filter', async ({ page }) => {
    await page.goto('/fr/products?category=hygiene&sub=gloves');
    await page
      .locator('.catalog__chips')
      .getByRole('button', { name: /Effacer tous les filtres/i })
      .click();
    await expect(page).toHaveURL(/\/fr\/products$/);
    // 295 records after the supplier reconciliation, shown as 293 cards: the two
    // colour lines (verrine goutte, calot) each display once.
    await expect(page.getByRole('status')).toContainText('293');
    // Back to the unfiltered catalogue: more results than the filtered view had.
    const cleared = Number((await page.getByRole('status').innerText()).match(/\d+/)?.[0] ?? '0');
    expect(cleared).toBeGreaterThan(100);
  });

  test('shows a real empty state rather than a blank grid', async ({ page }) => {
    await page.goto('/fr/products?q=zzzzqqqqnothing');
    await expect(page.getByText(/Aucun produit ne correspond/i)).toBeVisible();
  });

  test('facet counts never all collapse to zero when one filter is applied', async ({ page }) => {
    await page.goto('/fr/products?category=food');
    const labels = await page.locator('.filters__count').allTextContents();
    expect(labels.length).toBeGreaterThan(0);
    expect(labels.some((text) => !text.includes('(0)'))).toBe(true);
  });

  test('walks from catalogue to product to a pre-filled enquiry', async ({ page }) => {
    await page.goto('/fr/products/food');

    const firstCard = page.locator('fk-product-card').first();
    await firstCard.locator('.card__link').click();
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();

    if (!SHOW_PRICES) {
      // Without prices the product page's action is the panier, open to a
      // visitor without an account: the line waits in the browser.
      await page.locator('.pdp__add').click();
      await expect(page.locator('.pdp__added')).toBeVisible();
      await page.goto('/fr/cart');
      await expect(page.locator('.cart-line')).toHaveCount(1);
      await expect(page).not.toHaveURL(/\/login/);
      return;
    }

    // Scope to the product's own CTA — the header carries a separate,
    // differently-named contact link.
    await page
      .locator('.pdp__actions')
      .getByRole('link', { name: /Demander une information/i })
      .click();

    // The enquiry arrives with the product attached.
    await expect(page).toHaveURL(/\/contact\?product=/);
    await expect(page.locator('.contact__context')).toBeVisible();
  });
});

test.describe('home selection', () => {
  test('shows one family at a time and the arrows move to the next family', async ({ page }) => {
    await page.goto('/fr');
    const section = page.locator('fk-featured-section');
    await section.scrollIntoViewIfNeeded();
    const chips = section.locator('.selection__family');
    await expect(chips.nth(2)).toBeVisible();
    await expect(section.locator('fk-product-card')).toHaveCount(4);
    await expect(chips.first()).toHaveAttribute('aria-pressed', 'true');
    const first = await section.locator('.card__name').allInnerTexts();

    await chips.nth(1).click();
    await expect(chips.nth(1)).toHaveAttribute('aria-pressed', 'true');
    await expect(section.locator('.card__name').first()).not.toHaveText(first[0]!);
    await expect(section.locator('.selection__family-link')).toHaveAttribute('href', /sub=/);
  });
});

test.describe('without published prices', () => {
  test.skip(SHOW_PRICES, 'Prices are published.');

  for (const path of ['/fr', '/fr/products', '/fr/products/food/moutarde-de-dijon-dijona-200g']) {
    test(`${path} shows no amount anywhere`, async ({ page }) => {
      await page.goto(path);
      await page.waitForTimeout(2500);
      await expect(page.locator('main')).not.toContainText(/\d+[.,]\d{3}\s*TND/);
      await expect(page.locator('.card__price, .pdp__price')).toHaveCount(0);
    });
  }

  test('a card is the photograph, the name and the basket', async ({ page }) => {
    await page.goto('/fr/products/hygiene');
    const card = page.locator('fk-product-card').first();
    await expect(card.locator('.card__actions .btn--primary')).toHaveText(/Ajouter au panier/);
    await expect(card.locator('.card__brand')).toHaveCount(0);
  });
});

test.describe('product detail', () => {
  // Every product is priced from the supplier price lists since the 2026-09 reconciliation.
  test('displays the price as an amount and currency only', async ({ page }) => {
    test.skip(!SHOW_PRICES, 'Prices are hidden on the storefront.');
    await page.goto('/fr/products/food');
    await page.locator('fk-product-card .card__link').first().click();

    const price = page.locator('.pdp__price');
    await expect(price).toContainText(/\d+,\d{3} TND/);
    expect(await price.innerText()).not.toMatch(/\bHT\b|#/);
  });

  test('omits the technical section entirely when no datasheet exists', async ({ page }) => {
    await page.goto('/fr/products/food');
    await page.locator('fk-product-card .card__link').first().click();

    // This used to render a permanently disabled button reading "Fiche
    // technique non encore disponible". Correctly disabled, and still an
    // admission on a sales page that the company has not finished its
    // documentation. No datasheets exist for any product yet, so the section
    // does not appear at all; it returns the moment one is supplied.
    await expect(
      page.getByRole('button', { name: /Fiche technique non encore disponible/i }),
    ).toHaveCount(0);
    await expect(page.getByRole('heading', { name: /Fiche technique/i })).toHaveCount(0);

    // The page is still a complete product page with a way to ask.
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    await expect(page.locator('.pdp__add, .pdp__actions a').first()).toBeVisible();
  });

  test('shows related products so the page is never a dead end', async ({ page }) => {
    await page.goto('/fr/products/packaging');
    await page.locator('fk-product-card .card__link').first().click();
    await expect(page.locator('.pdp__related fk-product-card').first()).toBeVisible();
  });
});
