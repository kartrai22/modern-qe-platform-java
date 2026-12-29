package com.qe.pages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * Page Object for SauceDemo Inventory (Products) page.
 */
public class InventoryPage {

    private static final Logger log = LoggerFactory.getLogger(InventoryPage.class);

    private final Page page;
    private final Locator pageTitle;
    private final Locator inventoryItems;
    private final Locator cartBadge;

    public InventoryPage(Page page) {
        this.page = page;
        this.pageTitle = page.locator(".title");
        this.inventoryItems = page.locator(".inventory_item");
        this.cartBadge = page.locator(".shopping_cart_badge");
    }

    public InventoryPage assertLoaded(int expectedProductCount) {
        assertThat(pageTitle).hasText("Products");
        assertThat(inventoryItems).hasCount(expectedProductCount);
        log.info("Verified Products page loaded with {} items", expectedProductCount);
        return this;
    }

    public InventoryPage addItemToCartByName(String productName) {
        log.info("Adding product to cart: {}", productName);
        page.locator(".inventory_item")
                .filter(new Locator.FilterOptions().setHasText(productName))
                .locator("button")
                .click();
        return this;
    }

    public InventoryPage assertCartBadgeCount(int expectedCount) {
        assertThat(cartBadge).hasText(String.valueOf(expectedCount));
        log.info("Verified cart badge count={}", expectedCount);
        return this;
    }
}
