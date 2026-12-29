package com.qe.pages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.qe.utils.ConfigManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * Page Object for SauceDemo Login page.
 * Uses Playwright auto-waiting locators (no PageFactory or Thread.sleep).
 */
public class LoginPage {

    private static final Logger log = LoggerFactory.getLogger(LoginPage.class);

    private final Page page;
    private final Locator usernameInput;
    private final Locator passwordInput;
    private final Locator loginButton;
    private final Locator errorBanner;

    public LoginPage(Page page) {
        this.page = page;
        this.usernameInput = page.getByPlaceholder("Username");
        this.passwordInput = page.getByPlaceholder("Password");
        this.loginButton = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Login"));
        this.errorBanner = page.locator("[data-test='error']");
    }

    public LoginPage open() {
        String url = ConfigManager.getUiBaseUrl();
        log.info("Opening LoginPage: {}", url);
        page.navigate(url);
        return this;
    }

    public InventoryPage loginAs(String username, String password) {
        log.info("Signing in as user={}", username);
        usernameInput.fill(username);
        passwordInput.fill(password);
        loginButton.click();
        return new InventoryPage(page);
    }

    public LoginPage assertErrorContains(String expectedText) {
        assertThat(errorBanner).containsText(expectedText);
        return this;
    }
}
