package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StaffCustomerLookupTest {

	@TempDir
	Path dir;

	private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);
	private final CustomerID staff = new CustomerID("Staff");
	private final CustomerID alice = new CustomerID("asmith");
	private final CustomerID bob = new CustomerID("bsmith");
	private final CustomerID carol = new CustomerID("carol@example.com");

	private Path file() {
		return dir.resolve("customers.json");
	}

	private Account account(String name, double balance, String number, Account.Status status) {
		Account account = new Account(name, 0.0);
		account.setBalance(BigDecimal.valueOf(balance));
		if (number != null) {
			account.setAccountNumber(number);
		}
		account.restoreStatus(status);
		return account;
	}

	private Customer customer(int id, String fullName, String username, List<Account> accounts) {
		Customer customer = new Customer(id, fullName, "PasswOrd1", username);
		for (Account account : accounts) {
			customer.addLoadedAccount(account);
		}
		return customer;
	}

	private NewBank bank() throws IOException {
		HashMap<String, Customer> customers = new HashMap<>();
		Customer aliceCustomer = customer(1, "Alice Smith", "asmith",
				List.of(account("Savings", 1250.5, "00000101", Account.Status.ACTIVE),
						account("Cheque", 0.0, "00000102", Account.Status.CLOSED),
						account("Investment", 0.0, "00000103", Account.Status.IN_REVIEW)));
		Customer bobCustomer = customer(2, "Bob Smith", "bsmith",
				List.of(account("Savings", 300.0, "00000201", Account.Status.ACTIVE)));
		Customer carolCustomer = customer(3, "Carol Jones", "carol@example.com", List.of());
		customers.put(aliceCustomer.getUsername(), aliceCustomer);
		customers.put(bobCustomer.getUsername(), bobCustomer);
		customers.put(carolCustomer.getUsername(), carolCustomer);
		new CustomerDatabase(file().toString()).save(customers);
		return new NewBank(file().toString(), clock);
	}

	@Test
	void lookupByExactAccountNumberFindsOwnerAndShowsAllAccountStates() throws IOException {
		NewBank bank = bank();
		String expected = "Customer: Alice Smith (Username: asmith, ID: 1) | "
				+ "Accounts: Savings 00000101 (Active): 1250.5; Cheque 00000102 (Closed): 0.0; Investment 00000103 (InReview): 0.0 | "
				+ "Loans: None";
		assertEquals(expected, bank.processRequest(staff, "LOOKUP 00000101"));
		assertEquals(expected, bank.processRequest(staff, "LOOKUP 00000102"));
		assertEquals(expected, bank.processRequest(staff, "LOOKUP 00000103"));
	}

	@Test
	void lookupByUsernameIsCaseInsensitiveAndSupportsCustomerWithNoAccounts() throws IOException {
		NewBank bank = bank();
		assertEquals("Customer: Carol Jones (Username: carol@example.com, ID: 3) | Accounts: None | Loans: None",
				bank.processRequest(staff, "LOOKUP CAROL@EXAMPLE.COM"));
	}

	@Test
	void lookupByFullNameSupportsSpacesCaseInsensitivityAndMultipleSortedMatches() throws IOException {
		NewBank bank = bank();
		String aliceSummary = "Customer: Alice Smith (Username: asmith, ID: 1) | "
				+ "Accounts: Savings 00000101 (Active): 1250.5; Cheque 00000102 (Closed): 0.0; Investment 00000103 (InReview): 0.0 | "
				+ "Loans: None";
		String bobSummary = "Customer: Bob Smith (Username: bsmith, ID: 2) | "
				+ "Accounts: Savings 00000201 (Active): 300.0 | Loans: None";

		assertEquals(aliceSummary, bank.processRequest(staff, "LOOKUP alice smith"));
		assertEquals(aliceSummary + " || " + bobSummary, bank.processRequest(staff, "LOOKUP Smith"));
	}

	@Test
	void lookupShowsApprovedPendingRepaidAndRejectedLoansPlusLoanAccountTerms() throws IOException {
		NewBank bank = bank();
		// Loan #1: approved 500 over 12 months (owes 525.00), then partially repaid by
		// 100 -> owes 425.00
		assertEquals("SUCCESS: Loan application 1 is Pending", bank.processRequest(alice, "APPLYLOAN 500 12 Savings"));
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("SUCCESS: You now owe 425.0 on loan 1", bank.processRequest(alice, "DEPOSIT Loan 100"));

		// Loan #2: rejected, Loan #3: pending
		assertEquals("SUCCESS: Loan application 2 is Pending", bank.processRequest(alice, "APPLYLOAN 200 6 Savings"));
		assertEquals("SUCCESS", bank.processRequest(staff, "REJECTLOAN 2"));
		assertEquals("SUCCESS: Loan application 3 is Pending", bank.processRequest(alice, "APPLYLOAN 300 6 Savings"));

		String expected = "Customer: Alice Smith (Username: asmith, ID: 1) | "
				+ "Accounts: Savings 00000101 (Active): 1750.5; Cheque 00000102 (Closed): 0.0; "
				+ "Investment 00000103 (InReview): 0.0; Loan 00000104 (Active): 425.0 (5% a year, 12 months) | "
				+ "Loans: #1 500.00 owed 425.00 (12 months, Approved); #2 200.00 (6 months, Rejected); #3 300.00 (6 months, Pending)";

		assertEquals(expected, bank.processRequest(staff, "LOOKUP 00000104"));

		// Survives server restart with identical lookup output
		NewBank restarted = new NewBank(file().toString(), clock);
		assertEquals(expected, restarted.processRequest(staff, "LOOKUP asmith"));
	}

	@Test
	void fullyRepaidLoanShowsZeroOwedAndRepaidStatus() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS: Loan application 1 is Pending", bank.processRequest(bob, "APPLYLOAN 200 6 Savings"));
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
		// 200 over 6 months at 5%/yr owes 205.00
		assertEquals("SUCCESS: Loan 1 is fully repaid", bank.processRequest(bob, "TRANSFER Savings 00000202 205"));

		String expected = "Customer: Bob Smith (Username: bsmith, ID: 2) | "
				+ "Accounts: Savings 00000201 (Active): 295.0; Loan 00000202 (Closed): 0.0 (5% a year, 6 months) | "
				+ "Loans: #1 200.00 owed 0.00 (6 months, Repaid)";
		assertEquals(expected, bank.processRequest(staff, "LOOKUP bsmith"));
	}

	@Test
	void staffAccountsAreExcludedAndUnknownQueriesReturnNoMatchingCustomers() throws IOException {
		NewBank bank = bank();
		assertEquals("No matching customers", bank.processRequest(staff, "LOOKUP Staff"));
		assertEquals("No matching customers", bank.processRequest(staff, "LOOKUP 99999999"));
		assertEquals("No matching customers", bank.processRequest(staff, "LOOKUP Nobody"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"LOOKUP", "LOOKUP   "})
	void missingQueryReturnsUsageError(String command) throws IOException {
		NewBank bank = bank();
		String diskBefore = Files.readString(file());
		assertEquals("FAIL: Type LOOKUP <Query>, for example LOOKUP 00000101", bank.processRequest(staff, command));
		assertEquals(diskBefore, Files.readString(file()));
	}

	@Test
	void nonStaffAndInvalidSessionsAreRejected() throws IOException {
		NewBank bank = bank();
		assertEquals("FAIL: Only staff can look up customers", bank.processRequest(alice, "LOOKUP bsmith"));
		assertEquals("FAIL: Only staff can look up customers", bank.processRequest(alice, "LOOKUP"));
		assertEquals("FAIL: Not a staff command. Type MENU to see the staff menu",
				bank.processRequest(staff, "lookup asmith"));
		assertEquals("FAIL: No active customer session", bank.processRequest(null, "LOOKUP asmith"));
	}
}
