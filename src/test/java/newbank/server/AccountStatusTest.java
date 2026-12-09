package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

class AccountStatusTest {

	private static final JsonMapper MAPPER = JsonMapper.builder().addModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

	@TempDir
	Path dir;

	private final CustomerID alice = new CustomerID("alice");
	private final CustomerID bob = new CustomerID("bob");

	private Path file() {
		return dir.resolve("customers.json");
	}

	private Account account(String name, double balance, String number, Account.Status status,
			Transaction... transactions) {
		Account account = new Account(name, 0.0);
		account.setBalance(BigDecimal.valueOf(balance));
		if (number != null) {
			account.setAccountNumber(number);
		}
		for (Transaction tx : transactions) {
			account.addTransaction(tx);
		}
		account.restoreStatus(status);
		return account;
	}

	private Customer customer(int id, String username, String password, List<Account> accounts) {
		Customer customer = new Customer(id, username, password, username);
		for (Account account : accounts) {
			customer.addLoadedAccount(account);
		}
		return customer;
	}

	// Alice's Savings (00000101) and Bob's Savings (00000201), with these statuses.
	// Closed accounts must be empty, so they start with 0.
	private NewBank bank(Account.Status aliceStatus, Account.Status bobStatus) throws IOException {
		HashMap<String, Customer> customers = new HashMap<>();
		customers.put("alice", customer(1, "alice", "PasswOrd1", List
				.of(account("Savings", aliceStatus == Account.Status.CLOSED ? 0.0 : 100.0, "00000101", aliceStatus))));
		customers.put("bob", customer(2, "bob", "PasswOrd1",
				List.of(account("Savings", bobStatus == Account.Status.CLOSED ? 0.0 : 100.0, "00000201", bobStatus))));
		new CustomerDatabase(file().toString()).save(customers);
		return new NewBank(file().toString());
	}

	private NewBank bankWithCustomers(Customer... customerList) throws IOException {
		HashMap<String, Customer> customers = new HashMap<>();
		for (Customer c : customerList) {
			customers.put(c.getUsername(), c);
		}
		new CustomerDatabase(file().toString()).save(customers);
		return new NewBank(file().toString());
	}

	private String balances(NewBank bank) {
		return bank.processRequest(alice, "SHOWMYACCOUNTS") + " / " + bank.processRequest(bob, "SHOWMYACCOUNTS");
	}

	// ---- the four statuses ----

	@Test
	void statusesAreShownAsInTheTicket() {
		assertEquals("InReview", Account.Status.IN_REVIEW.toString());
		assertEquals("Active", Account.Status.ACTIVE.toString());
		assertEquals("Inactive", Account.Status.INACTIVE.toString());
		assertEquals("Closed", Account.Status.CLOSED.toString());
		assertEquals(4, Account.Status.values().length);
	}

	@ParameterizedTest
	@EnumSource(Account.Status.class)
	void everyStatusSurvivesARestart(Account.Status status) throws IOException {
		NewBank bank = bank(status, Account.Status.ACTIVE);
		String amount = status == Account.Status.CLOSED ? "0.0" : "100.0";
		String expected = "Savings | 00000101 | " + status + " | " + amount;
		assertEquals(expected, bank.processRequest(alice, "SHOWACCOUNTDETAILS"));
		assertEquals(status,
				new CustomerDatabase(file().toString()).load().get("alice").getAccount("Savings").getStatus());
	}

	@Test
	void newAccountsStartInReviewAndStayInReviewAfterARestart() {
		NewBank bank = new NewBank(file().toString());
		bank.registerCustomer("Alice", "alice", "Passw0rd1");
		assertEquals("SUCCESS", bank.processRequest(alice, "NEWACCOUNT Savings"));
		String expected = "Savings | 00000501 | InReview | 0.0";
		assertEquals(expected, bank.processRequest(alice, "SHOWACCOUNTDETAILS"));
		assertEquals(expected, new NewBank(file().toString()).processRequest(alice, "SHOWACCOUNTDETAILS"));
	}

	@Test
	void accountsWithoutExplicitStatusDefaultToActiveWhenSerialized() throws IOException {
		Account defaultAccount = account("Savings", 100.0, "00000101", Account.Status.ACTIVE);
		Customer aliceCustomer = customer(1, "alice", "PasswOrd1", List.of(defaultAccount));
		String jsonLine = MAPPER.writeValueAsString(aliceCustomer).replace(",\"status\":\"Active\"", "");
		Files.writeString(file(), jsonLine + System.lineSeparator());

		Account loaded = new CustomerDatabase(file().toString()).load().get("alice").getAccount("Savings");
		assertEquals(Account.Status.ACTIVE, loaded.getStatus());
	}

	// ---- sending and receiving ----

	@ParameterizedTest
	@EnumSource(value = Account.Status.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
	void onlyActiveAccountsCanSend(Account.Status status) throws IOException {
		NewBank bank = bank(status, Account.Status.ACTIVE);
		String before = balances(bank);
		String disk = Files.readString(file());
		assertEquals("FAIL: Your Savings account is " + status + ". Only Active accounts can send money",
				bank.processRequest(alice, "TRANSFER Savings 00000201 1"));
		assertEquals(before, balances(bank));
		assertEquals(disk, Files.readString(file()));
	}

	@ParameterizedTest
	@EnumSource(value = Account.Status.class, names = {"ACTIVE", "INACTIVE"})
	void activeAndInactiveAccountsCanReceive(Account.Status status) throws IOException {
		NewBank bank = bank(Account.Status.ACTIVE, status);
		assertEquals("SUCCESS", bank.processRequest(alice, "TRANSFER Savings 00000201 25.50"));
		assertEquals("Savings: 74.5 / Savings: 125.5", balances(bank));
		assertEquals("Savings | 00000201 | " + status + " | 125.5", bank.processRequest(bob, "SHOWACCOUNTDETAILS"));
	}

	@ParameterizedTest
	@EnumSource(value = Account.Status.class, names = {"IN_REVIEW", "CLOSED"})
	void inReviewAndClosedAccountsCannotReceive(Account.Status status) throws IOException {
		NewBank bank = bank(Account.Status.ACTIVE, status);
		String before = balances(bank);
		String disk = Files.readString(file());
		assertEquals("FAIL: The receiving account cannot receive money",
				bank.processRequest(alice, "TRANSFER Savings 00000201 1"));
		assertEquals(before, balances(bank));
		assertEquals(disk, Files.readString(file()));
	}

	// ---- closing ----

	@Test
	void accountWithMoneyCannotBeClosed() {
		Account account = new Account("Savings", 0.01);
		assertThrows(IllegalArgumentException.class, () -> account.setStatus(Account.Status.CLOSED));
		assertEquals(Account.Status.ACTIVE, account.getStatus());
	}

	@ParameterizedTest
	@EnumSource(Account.Status.class)
	void emptyAccountCanBeClosedFromAnyStatus(Account.Status status) {
		Account account = new Account("Savings", 0.0);
		account.setStatus(status);
		account.setStatus(Account.Status.CLOSED);
		assertEquals(Account.Status.CLOSED, account.getStatus());
	}

	@ParameterizedTest
	@EnumSource(value = Account.Status.class, names = "CLOSED", mode = EnumSource.Mode.EXCLUDE)
	void closedAccountCannotBeReopened(Account.Status status) throws IOException {
		bank(Account.Status.CLOSED, Account.Status.ACTIVE);
		// loaded from the file, so this also shows that closing lasts after a restart
		Account account = new CustomerDatabase(file().toString()).load().get("alice").getAccount("Savings");
		assertThrows(IllegalArgumentException.class, () -> account.setStatus(status));
		assertEquals(Account.Status.CLOSED, account.getStatus());
	}

	// ---- opening a type again after closing it ----

	private NewBank bankWithAliceAccounts(Account... aliceAccounts) throws IOException {
		Customer aliceCustomer = customer(1, "alice", "PasswOrd1", List.of(aliceAccounts));
		Customer bobCustomer = customer(2, "bob", "PasswOrd1",
				List.of(account("Savings", 100.0, "00000201", Account.Status.ACTIVE)));
		return bankWithCustomers(aliceCustomer, bobCustomer);
	}

	@Test
	void closedTypeCanBeOpenedAgainWithANewNumber() throws IOException {
		NewBank bank = bankWithAliceAccounts(account("Savings", 0.0, "00000101", Account.Status.CLOSED));
		assertEquals("SUCCESS", bank.processRequest(alice, "NEWACCOUNT Savings"));
		String expected = "Savings | 00000101 | Closed | 0.0; Savings | 00000102 | InReview | 0.0";
		assertEquals(expected, bank.processRequest(alice, "SHOWACCOUNTDETAILS"));
		assertEquals(expected, new NewBank(file().toString()).processRequest(alice, "SHOWACCOUNTDETAILS"));
		assertEquals("FAIL: You already have a Savings account", bank.processRequest(alice, "NEWACCOUNT Savings"));
	}

	@ParameterizedTest
	@EnumSource(value = Account.Status.class, names = "CLOSED", mode = EnumSource.Mode.EXCLUDE)
	void anyOpenAccountStillBlocksASecondOne(Account.Status status) throws IOException {
		NewBank bank = bankWithAliceAccounts(account("Savings", 0.0, "00000101", status));
		assertEquals("FAIL: You already have a Savings account", bank.processRequest(alice, "NEWACCOUNT Savings"));
	}

	@Test
	void commandsUseTheOpenAccountWhicheverComesFirst() throws IOException {
		Account closed = account("Savings", 0.0, "00000101", Account.Status.CLOSED,
				new Transaction(0.0, LocalDate.of(2026, 11, 1), "Old"));
		Account open = account("Savings", 50.0, "00000102", Account.Status.ACTIVE,
				new Transaction(50.0, LocalDate.of(2026, 11, 20), "New"));

		for (Account[] ordered : new Account[][]{{closed, open}, {open, closed}}) {
			NewBank bank = bankWithAliceAccounts(ordered);
			assertEquals("50.0 | 2026-11-20 | New", bank.processRequest(alice, "SHOWACTIVITY Savings"));
			assertEquals("SUCCESS", bank.processRequest(alice, "TRANSFER Savings 00000201 10"));
			assertEquals("Savings: 110.0", bank.processRequest(bob, "SHOWMYACCOUNTS"));
			assertEquals("FAIL: The receiving account cannot receive money",
					bank.processRequest(bob, "TRANSFER Savings 00000101 1"));
			assertEquals("SUCCESS", bank.processRequest(bob, "TRANSFER Savings 00000102 1"));
		}
	}

	@Test
	void latestClosedAccountIsShownWhenNoneIsOpen() throws IOException {
		NewBank bank = bankWithAliceAccounts(
				account("Savings", 0.0, "00000101", Account.Status.CLOSED,
						new Transaction(0.0, LocalDate.of(2026, 11, 1), "First")),
				account("Savings", 0.0, "00000102", Account.Status.CLOSED,
						new Transaction(0.0, LocalDate.of(2026, 11, 2), "Second")));
		assertEquals("0.0 | 2026-11-02 | Second", bank.processRequest(alice, "SHOWACTIVITY Savings"));
		assertEquals("FAIL: Your Savings account is Closed. Only Active accounts can send money",
				bank.processRequest(alice, "TRANSFER Savings 00000201 1"));
	}

	// ---- SHOWMYACCOUNTS ----

	@Test
	void closedAccountsAreHiddenFromShowMyAccounts() throws IOException {
		NewBank bank = bankWithAliceAccounts(account("Savings", 0.0, "00000101", Account.Status.CLOSED),
				account("Cheque", 5.0, "00000102", Account.Status.ACTIVE),
				account("Investment", 0.0, "00000103", Account.Status.CLOSED),
				account("Savings", 7.0, "00000104", Account.Status.ACTIVE));
		assertEquals("Cheque: 5.0, Savings: 7.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals(
				"Savings | 00000101 | Closed | 0.0; Cheque | 00000102 | Active | 5.0; "
						+ "Investment | 00000103 | Closed | 0.0; Savings | 00000104 | Active | 7.0",
				bank.processRequest(alice, "SHOWACCOUNTDETAILS"));
	}

	@Test
	void showMyAccountsSaysNoAccountsWhenEveryAccountIsClosed() throws IOException {
		NewBank bank = bankWithAliceAccounts(account("Savings", 0.0, "00000101", Account.Status.CLOSED));
		assertEquals("No accounts", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@ParameterizedTest
	@EnumSource(value = Account.Status.class, names = "CLOSED", mode = EnumSource.Mode.EXCLUDE)
	void everyOtherStatusIsStillShown(Account.Status status) throws IOException {
		NewBank bank = bankWithAliceAccounts(account("Savings", 5.0, "00000101", status));
		assertEquals("Savings: 5.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	// ---- limits and damaged files ----

	@Test
	void customerCannotRunOutOfTheirOwnAccountNumbers() throws IOException {
		Account[] closedAccounts = new Account[98];
		for (int i = 1; i <= 98; i++) {
			closedAccounts[i - 1] = account("Savings", 0.0, String.format("%08d", 100 + i), Account.Status.CLOSED);
		}
		NewBank bank = bankWithAliceAccounts(closedAccounts);
		assertEquals("SUCCESS", bank.processRequest(alice, "NEWACCOUNT Savings"));
		assertEquals("FAIL: You cannot open any more accounts", bank.processRequest(alice, "NEWACCOUNT Cheque"));
		// the file still loads, so no number was used twice
		assertNotNull(new NewBank(file().toString()).checkLogInDetails("bob", "PasswOrd1"));
	}

	@Test
	void malformedJsonLineInFileIsRejected() throws IOException {
		Files.writeString(file(), "{not valid json\n");
		assertThrows(IOException.class, () -> new CustomerDatabase(file().toString()).load());
	}
}
