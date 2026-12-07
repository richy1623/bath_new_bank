package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MenuAndInputValidationTest {

	@TempDir
	Path dir;

	private final Clock clock = Clock.fixed(Instant.parse("2026-12-05T12:00:00Z"), ZoneOffset.UTC);

	private NewBank newBank() {
		return new NewBank(dir.resolve("customers.json").toString(), clock);
	}

	private String runSession(NewBank bank, String... lines) {
		String input = String.join("\n", lines) + "\n";
		StringWriter output = new StringWriter();
		NewBankClientHandler handler = new NewBankClientHandler(bank, new BufferedReader(new StringReader(input)),
				new PrintWriter(output, true));
		handler.run();
		return output.toString();
	}

	@Test
	void welcomeMenuHasThreeSequentialOptionsAndRejectsInvalidChoices() {
		NewBank bank = newBank();
		String out = runSession(bank, "abc", "-2", "0", "99", "3");

		assertTrue(
				out.contains("1. Log in\n2. Register\n3. Exit") || out.contains("1. Log in\r\n2. Register\r\n3. Exit"));
		assertFalse(out.contains("0. Back"));
		assertTrue(out.contains("Invalid choice: please enter a number from 1 to 3:"));
		assertTrue(out.contains("Invalid choice: menu option cannot be negative."));
		assertTrue(out.contains("Invalid choice: 0 is not on this menu."));
		assertTrue(out.contains("Invalid choice: 99 is not on this menu."));
		assertTrue(out.contains("Goodbye!"));
	}

	@Test
	void customerNumberedMenuValidatesAmountsAndSubMenusHaveSequentialBackAndExit() {
		NewBank bank = newBank();
		String out = runSession(bank,
				// Log in as Bhagy (blank password)
				"1", "Bhagy", "",
				// Invalid menu entries on Customer Menu (1..10)
				"hello", "-1", "0", "42",
				// 1. View accounts summary
				"1",
				// 5. Deposit: sub-menu has 1..4, 5. Back, 6. Exit -> test invalid, then 1
				// (Savings), then invalid amounts, then 50.25
				"5", "xyz", "1", "abc", "-20", "12.345", "0", "50.25",
				// 6. Withdraw: sub-menu has 1..3, 4. Back, 5. Exit -> press 4 (Back) so balance
				// stays 1050.25
				"6", "4",
				// 6. Withdraw: Savings, enter BACK at amount prompt -> balance still 1050.25
				"6", "1", "BACK",
				// 6. Withdraw: Savings, test negative & letter amounts, then withdraw 25.25 ->
				// 1025.0
				"6", "1", "-5", "ten", "25.25",
				// 10. Log out -> back to Welcome Menu -> 3. Exit
				"10", "3");

		assertTrue(out.contains("=== Customer Menu ==="));
		assertTrue(out.contains("10. Log out"));
		assertTrue(out.contains("11. Exit"));
		assertFalse(out.contains("0. Back"));
		assertTrue(out.contains("Invalid amount: please enter a positive number with at most 2 decimal places."));
		assertTrue(out.contains("Invalid amount: amount cannot be negative. Please enter a positive amount."));
		assertTrue(out.contains("Invalid amount: amount must be between 0.01 and 999999999999.99."));
		assertTrue(out.contains("SUCCESS: New balance is 1050.25"));
		assertTrue(out.contains("SUCCESS: New balance is 1025.0"));
		assertTrue(out.contains("Log Out Successful. Goodbye Bhagy."));
		assertEquals("Savings: 1025.0", bank.processRequest(new CustomerID("Bhagy"), "SHOWMYACCOUNTS"));
	}

	@Test
	void customerTransferAndLoanMenusValidateDigitsAmountsAndMonthsAndAskAgain() {
		NewBank bank = newBank();
		String out = runSession(bank, "1", "Bhagy", "",
				// 7. Transfer: Savings -> test letters & negative account number -> Christina
				// (00000201) -> negative & valid amount
				"7", "1", "notanumber", "-100", "00000201", "-10", "100.00",
				// 8. Apply for loan: Savings -> test below-min, negative, letters, then 500 ->
				// test negative, letters, out-of-range months, then 12
				"8", "1", "50", "-200", "abc", "500", "-3", "months", "30", "12",
				// 9. View my loans
				"9",
				// 11. Exit directly from Customer Menu
				"11");

		assertTrue(out.contains("Invalid account number: please enter digits only (e.g. 00000201)."));
		assertTrue(out.contains("Invalid amount: amount must be between 100.00 and 1000.00."));
		assertTrue(out.contains("Invalid number: value cannot be negative."));
		assertTrue(out.contains("Invalid number: please enter a whole number from 3 to 24."));
		assertTrue(out.contains("Invalid number: value must be between 3 and 24."));
		assertTrue(out.contains("SUCCESS: Loan application 1 is Pending"));
		assertTrue(out.contains("1 | 500.00 | 12 months | 00000101 | Pending"));
		assertEquals("Savings: 900.0", bank.processRequest(new CustomerID("Bhagy"), "SHOWMYACCOUNTS"));
		assertEquals("Savings: 1600.0", bank.processRequest(new CustomerID("Christina"), "SHOWMYACCOUNTS"));
	}

	@Test
	void staffNumberedMenuValidatesIdsAccountNumbersStatusSubMenuAndLookup() throws IOException {
		NewBank bank = newBank();
		// Customer opens a new Cheque account (00000102, InReview) and applies for loan
		// #1
		assertEquals("SUCCESS", bank.processRequest(new CustomerID("Bhagy"), "NEWACCOUNT Cheque"));
		assertEquals("SUCCESS: Loan application 1 is Pending",
				bank.processRequest(new CustomerID("Bhagy"), "APPLYLOAN 400 6 Savings"));

		String out = runSession(bank,
				// Log in as Staff
				"1", "Staff", "staff123",
				// Invalid choice on Staff Menu (1..9)
				"abc", "-3", "0",
				// 1. View pending accounts
				"1",
				// 2. Approve account: test letters & negative, then 00000102
				"2", "abc", "-1", "00000102",
				// 4. View pending loans
				"4",
				// 5. Approve loan: test letters, negative & zero, then 1
				"5", "abc", "-1", "0", "1",
				// 7. Change account status: 00000102 -> status sub-menu has 1..4, 5. Back, 6.
				// Exit -> test Back (5) first, then set Inactive (2)
				"7", "00000102", "5", "7", "00000102", "bad", "2",
				// 8. Look up customer: empty query asks again, then Bhagy
				"8", "   ", "Bhagy",
				// 9. Log out -> back to Welcome Menu -> 3. Exit
				"9", "3");

		assertTrue(out.contains("=== Staff Menu ==="));
		assertTrue(out.contains("9. Log out"));
		assertTrue(out.contains("10. Exit"));
		assertTrue(out.contains("00000102 | Bhagy | Cheque"));
		assertTrue(out.contains("Invalid ID: ID cannot be negative."));
		assertTrue(out.contains("Invalid ID: please enter a positive whole number (e.g. 1)."));
		assertTrue(out.contains("Search query cannot be empty. Please try again."));
		assertTrue(out.contains("Customer: Bhagy (Username: Bhagy, ID: 1)"));
		assertTrue(out.contains("Cheque 00000102 (Inactive): 0.0"));
		assertTrue(out.contains("Loan 00000103 (Active): 410.0 (5% a year, 6 months)"));
		assertTrue(out.contains("Log Out Successful. Goodbye Staff."));
		assertTrue(out.contains("Goodbye!"));
	}

	@Test
	void registerFlowValidatesInputsLiteralsAndSubMenusSupportBackAndExit() {
		NewBank bank = newBank();
		String out = runSession(bank,
				// Register a user whose full name is "Back" and username is "exit" (treated
				// literally, not as navigation keywords)
				"2", "Back", "exit", "BackExit1",
				// Complete another registration (retrying empty name, spaced username, empty
				// password)
				"2", "   ", "Alice Smith", "bad user", "asmith", "", "My Secret Pass1",
				// Log in as "exit", view summary (No accounts), log out
				"1", "exit", "BackExit1", "1", "10",
				// Log in as asmith, open Open Account sub-menu (1..3, 4. Back, 5. Exit), choose
				// 5 (Exit) straight from sub-menu
				"1", "asmith", "My Secret Pass1", "3", "5");

		assertTrue(out.contains("Full name cannot be empty. Please try again."));
		assertTrue(out.contains("Invalid username: username cannot contain spaces. Please try again."));
		assertTrue(out.contains("Password cannot be empty. Please try again."));
		assertTrue(out.contains("SUCCESS"));
		assertNotNull(bank.checkLogInDetails("exit", "BackExit1"));
		assertNotNull(bank.checkLogInDetails("asmith", "My Secret Pass1"));
		assertTrue(out.contains("Log Out Successful. Goodbye exit."));
		assertTrue(out.endsWith("Goodbye!\n") || out.endsWith("Goodbye!\r\n"));
	}

	@Test
	void unexpectedDisconnectEndsHandlerCleanlyWithoutThrowing() {
		NewBank bank = newBank();
		assertDoesNotThrow(() -> runSession(bank, "1", "Bhagy"));
	}
}
