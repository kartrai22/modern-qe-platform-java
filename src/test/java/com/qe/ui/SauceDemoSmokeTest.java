package com.qe.ui;

import com.qe.pages.LoginPage;
import com.qe.utils.BaseUiTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("ui")
public class SauceDemoSmokeTest extends BaseUiTest {

    @Test
    @DisplayName("Valid user can login and see Products page")
    void shouldLoginSuccessfully() {
        new LoginPage(page)
                .open()
                .loginAs("standard_user", "secret_sauce")
                .assertLoaded(6);

        log.info("PASS: Login smoke test completed");
    }

    @Test
    @DisplayName("Locked out user sees clear error message")
    void shouldShowErrorForLockedOutUser() {
        LoginPage loginPage = new LoginPage(page).open();
        loginPage.loginAs("locked_out_user", "secret_sauce");
        loginPage.assertErrorContains("locked out");

        log.info("PASS: Locked out user error banner verified");
    }

    @Test
    @DisplayName("User can add items to cart and see updated badge count")
    void shouldAddItemsToCart() {
        new LoginPage(page)
                .open()
                .loginAs("standard_user", "secret_sauce")
                .assertLoaded(6)
                .addItemToCartByName("Sauce Labs Backpack")
                .addItemToCartByName("Sauce Labs Bike Light")
                .assertCartBadgeCount(2);

        log.info("PASS: Cart badge updated to 2");
    }
}
