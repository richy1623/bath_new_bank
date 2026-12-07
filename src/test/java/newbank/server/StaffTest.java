package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

class StaffTest {

	private static final JsonMapper MAPPER = JsonMapper.builder().addModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

	@TempDir
	Path dir;

	private final CustomerID staff = new CustomerID("Staff");
	private final CustomerID alice = new CustomerID("alice");
	private final CustomerID bob = new CustomerID("bob");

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

	private Customer customer(int id, String username, String password, Customer.Role role, List<Account> accounts) {
		Customer customer = new Customer(id, username, password, username);
		customer.setRole(role);
		for (Account account : accounts) {
			customer.addLoadedAccount(account);
		}
		return customer;
	}

	private NewBank bankWithCustomers(Customer... customerList) throws IOException {
		HashMap<String, Customer> customers = new HashMap<>();
		for (Customer c : customerList) {
			customers.put(c.getUsername(), c);
		}
		new CustomerDatabase(file().toString()).save(customers);
		return new NewBank(file().toString());
	}

	// Alice has an InReview Savings (00000101) and an empty Active Cheque
	// (00000102); Bob has an Active Savings (00000201) with 100 in it
	private NewBank bank() throws IOException {
		Customer aliceCustomer = customer(1, "alice", "Password12", Customer.Role.CUSTOMER,
				List.of(account("Savings", 0.0, "00000101", Account.Status.IN_REVIEW),
						account("Cheque", 0.0, "00000102", Account.Status.ACTIVE)));
		Customer bobCustomer = customer(2, "bob", "Password12", Customer.Role.CUSTOMER,
				List.of(account("Savings", 100.0, "00000201", Account.Status.ACTIVE)));
		return bankWithCustomers(aliceCustomer, bobCustomer);
	}

	private String details(NewBank bank, CustomerID who) {
		return bank.processRequest(who, "SHOWACCOUNTDETAILS");
	}

	// ---- the default staff user ----

	@Test
	void firstRunAddsTheDefaultStaffUser() throws IOException {
		NewBank bank = new NewBank(file().toString());
		assertNotNull(bank.checkLogInDetails("Staff", "staff123"));
		Customer loaded = new CustomerDatabase(file().toString()).load().get("Staff");
		assertNotNull(loaded);
		assertTrue(loaded.isStaff());
	}

	@Test
	void olderFileWithoutStaffGetsOneAndKeepsItsCustomers() throws IOException {
		NewBank bank = bankWithCustomers(customer(7, "alice", "Password12", Customer.Role.CUSTOMER,
				List.of(account("Savings", 5.0, "00000701", Account.Status.ACTIVE))));
		assertNotNull(bank.checkLogInDetails("Staff", "staff123"));
		assertNotNull(bank.checkLogInDetails("alice", "Password12"));
		Customer loaded = new CustomerDatabase(file().toString()).load().get("Staff");
		assertEquals(8, loaded.getId());
		assertTrue(loaded.isStaff());
	}

	@Test
	void staffUserIsNotAddedTwice() throws IOException {
		new NewBank(file().toString());
		new NewBank(file().toString());
		long staffCount = new CustomerDatabase(file().toString()).load().values().stream().filter(Customer::isStaff)
				.count();
		assertEquals(1, staffCount);
	}

	@Test
	void customerAlreadyCalledStaffIsLeftAlone() throws IOException {
		bankWithCustomers(customer(1, "Staff", "Password12", Customer.Role.CUSTOMER, List.of()));
		NewBank bank = new NewBank(file().toString());
		assertNull(bank.checkLogInDetails("Staff", "staff123"));
		assertFalse(new CustomerDatabase(file().toString()).load().get("Staff").isStaff());
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "wrong", "Staff123"})
	void staffNeedsTheRightPassword(String password) {
		NewBank bank = new NewBank(file().toString());
		assertNull(bank.checkLogInDetails("Staff", password));
	}

	// ---- roles in the file ----

	@Test
	void entriesWithoutExplicitRoleDefaultToCustomerWhenSerialized() throws IOException {
		Customer aliceCustomer = customer(1, "alice", "Password12", Customer.Role.CUSTOMER,
				List.of(account("Savings", 1.0, "00000101", Account.Status.ACTIVE)));
		String jsonLine = MAPPER.writeValueAsString(aliceCustomer).replace(",\"role\":\"CUSTOMER\"", "");
		Files.writeString(file(), jsonLine + System.lineSeparator());

		assertEquals(Customer.Role.CUSTOMER, new CustomerDatabase(file().toString()).load().get("alice").getRole());
	}

	@Test
	void unknownRoleMeansTheFileIsDamaged() throws IOException {
		Customer aliceCustomer = customer(1, "alice", "Password12", Customer.Role.CUSTOMER, List.of());
		String jsonLine = MAPPER.writeValueAsString(aliceCustomer).replace("\"CUSTOMER\"", "\"ADMIN\"");
		Files.writeString(file(), jsonLine + System.lineSeparator());

		assertThrows(IOException.class, () -> new CustomerDatabase(file().toString()).load());
	}

	@Test
	void registerAlwaysCreatesACustomer() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS", bank.registerCustomer("Carol", "carol", "Passw0rd1"));
		assertEquals("FAIL: Only staff can change account statuses",
				bank.processRequest(new CustomerID("carol"), "SETSTATUS 00000101 Active"));
		assertFalse(new CustomerDatabase(file().toString()).load().get("carol").isStaff());
	}

	// ---- SETSTATUS ----

	@Test
	void staffCanApproveANewAccountSoItCanBeUsed() throws IOException {
		NewBank bank = bank();
		assertEquals("FAIL: The receiving account cannot receive money",
				bank.processRequest(bob, "TRANSFER Savings 00000101 10"));
		assertEquals("SUCCESS", bank.processRequest(staff, "SETSTATUS 00000101 Active"));
		assertEquals("SUCCESS", bank.processRequest(bob, "TRANSFER Savings 00000101 10"));
		assertEquals("Savings | 00000101 | Active | 10.0; Cheque | 00000102 | Active | 0.0", details(bank, alice));
	}

	@Test
	void statusChangeSurvivesARestart() throws IOException {
		bank().processRequest(staff, "SETSTATUS 00000201 Inactive");
		assertEquals("Savings | 00000201 | Inactive | 100.0", details(new NewBank(file().toString()), bob));
	}

	@ParameterizedTest
	@ValueSource(strings = {"Inactive", "inactive", "INACTIVE"})
	void statusNamesIgnoreCase(String status) throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS", bank.processRequest(staff, "SETSTATUS 00000201 " + status));
		assertEquals("Savings | 00000201 | Inactive | 100.0", details(bank, bob));
	}

	@Test
	void staffCanCloseAnEmptyAccount() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS", bank.processRequest(staff, "SETSTATUS 00000102 Closed"));
		assertEquals("Savings: 0.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void accountWithMoneyCannotBeClosed() throws IOException {
		NewBank bank = bank();
		assertEquals("FAIL: An account can only be closed when its balance is 0",
				bank.processRequest(staff, "SETSTATUS 00000201 Closed"));
		assertEquals("Savings | 00000201 | Active | 100.0", details(bank, bob));
	}

	@Test
	void closedAccountCannotBeReopened() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "SETSTATUS 00000102 Closed");
		assertEquals("FAIL: A closed account cannot be reopened",
				bank.processRequest(staff, "SETSTATUS 00000102 Active"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"SETSTATUS", "SETSTATUS 00000101", "SETSTATUS 00000101 Active extra"})
	void wrongFormatIsExplained(String request) throws IOException {
		assertEquals("FAIL: Type SETSTATUS <AccountNumber> <Status>, for example SETSTATUS 00000102 Active",
				bank().processRequest(staff, request));
	}

	@ParameterizedTest
	@ValueSource(strings = {"Open", "IN_REVIEW", "Dormant", "1"})
	void unknownStatusIsRejected(String status) throws IOException {
		assertEquals("FAIL: Status must be InReview, Active, Inactive or Closed",
				bank().processRequest(staff, "SETSTATUS 00000101 " + status));
	}

	@Test
	void unknownAccountIsRejected() throws IOException {
		assertEquals("FAIL: Account 99999999 not found", bank().processRequest(staff, "SETSTATUS 99999999 Active"));
	}

	@Test
	void failedSaveLeavesTheStatusUnchanged() throws IOException {
		NewBank bank = bank();
		Files.delete(file());
		Files.createDirectory(file()); // saving now fails on every OS
		assertEquals("FAIL: Your details could not be saved, please try again later",
				bank.processRequest(staff, "SETSTATUS 00000102 Closed"));
		assertEquals("Savings | 00000101 | InReview | 0.0; Cheque | 00000102 | Active | 0.0", details(bank, alice));
	}

	// ---- staff and customers keep to their own commands ----

	@ParameterizedTest
	@ValueSource(strings = {"SHOWMYACCOUNTS", "SHOWACCOUNTDETAILS", "NEWACCOUNT Savings", "SHOWACTIVITY Savings",
			"TRANSFER Savings 00000201 1", "HELLO"})
	void staffCannotBank(String request) throws IOException {
		assertEquals("FAIL: Not a staff command. Type MENU to see the staff menu",
				bank().processRequest(staff, request));
	}

	@Test
	void customersCannotChangeStatuses() throws IOException {
		NewBank bank = bank();
		assertEquals("FAIL: Only staff can change account statuses",
				bank.processRequest(alice, "SETSTATUS 00000101 Active"));
		assertEquals("Savings | 00000101 | InReview | 0.0; Cheque | 00000102 | Active | 0.0", details(bank, alice));
	}

	// ---- logging in and the staff menu ----

	@Test
	void staffLoginOpensTheStaffMenu() throws IOException {
		NewBank bank = bank();
		CustomerID id = bank.checkLogInDetails("Staff", "staff123");
		assertEquals("Log In Successful. Staff menu: PENDING, APPROVE <AccountNumber>, REJECT <AccountNumber>, "
				+ "PENDINGLOANS, APPROVELOAN <LoanId>, REJECTLOAN <LoanId>, "
				+ "LOOKUP <Query>, SETSTATUS <AccountNumber> <Status>, MENU, LOGOUT", bank.loginMessage(id));
	}

	@Test
	void customerLoginKeepsTheUsualPrompt() throws IOException {
		NewBank bank = bank();
		CustomerID id = bank.checkLogInDetails("alice", "Password12");
		assertEquals("Log In Successful. What do you want to do?", bank.loginMessage(id));
	}

	@Test
	void staffLoginFollowsTheRoleInTheFileNotTheUsername() throws IOException {
		// a staff user with another name gets the menu; a customer called "staff"
		// doesn't
		bankWithCustomers(customer(1, "manager", "Password12", Customer.Role.STAFF, List.of()),
				customer(2, "staff", "Password12", Customer.Role.CUSTOMER, List.of()));
		NewBank bank = new NewBank(file().toString());
		assertEquals("Log In Successful. " + NewBank.STAFF_MENU,
				bank.loginMessage(bank.checkLogInDetails("manager", "Password12")));
		assertEquals("Log In Successful. What do you want to do?",
				bank.loginMessage(bank.checkLogInDetails("staff", "Password12")));
	}

	@Test
	void menuShowsTheStaffMenuAgain() throws IOException {
		assertEquals(NewBank.STAFF_MENU, bank().processRequest(staff, "MENU"));
	}

	@Test
	void customersCannotOpenTheStaffMenu() throws IOException {
		assertEquals("FAIL: Only staff can use the staff menu", bank().processRequest(alice, "MENU"));
	}
}
