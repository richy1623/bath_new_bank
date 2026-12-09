package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import newbank.server.loans.services.LoanService;

class LoanApplicationTest {

	@TempDir
	Path dir;

	private final CustomerID alice = new CustomerID("alice");
	private final CustomerID bob = new CustomerID("bob");
	private final CustomerID staff = new CustomerID("Staff");

	private Path customersFile() {
		return dir.resolve("customers.json");
	}

	private Path loansFile() {
		return dir.resolve("loans_database.txt");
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

	private Customer customer(int id, String username, String password, List<Account> accounts) {
		Customer customer = new Customer(id, username, password, username);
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
		new CustomerDatabase(customersFile().toString()).save(customers);
		return restart();
	}

	// Alice has an Active Savings (00000101) and an InReview Cheque (00000102);
	// Bob has an Active Savings (00000201)
	private NewBank bank() throws IOException {
		Customer aliceCustomer = customer(1, "alice", "PasswOrd1",
				List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE),
						account("Cheque", 0.0, "00000102", Account.Status.IN_REVIEW)));
		Customer bobCustomer = customer(2, "bob", "PasswOrd1",
				List.of(account("Savings", 0.0, "00000201", Account.Status.ACTIVE)));
		return bankWithCustomers(aliceCustomer, bobCustomer);
	}

	private NewBank restart() {
		return new NewBank(customersFile().toString());
	}

	// ---- applying ----

	@Test
	void applicationIsSavedAsPending() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS: Loan application 1 is Pending", bank.processRequest(alice, "APPLYLOAN 500 12 Savings"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Pending", bank.processRequest(alice, "MYLOANS"));
		// the last field (the Loan account) stays empty until the loan is approved
		assertEquals("1,alice,500.00,500.00,0.05,12,00000101,PENDING,", Files.readString(loansFile()).trim());
	}

	@Test
	void applicationSurvivesARestart() throws IOException {
		bank().processRequest(alice, "APPLYLOAN 250.50 6 savings");
		assertEquals("1 | 250.50 | 6 months | 00000101 | Pending", restart().processRequest(alice, "MYLOANS"));
	}

	@Test
	void applyingDoesNotChangeTheAccount() throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "APPLYLOAN 500 12 Savings");
		assertEquals("Savings: 50.0, Cheque: 0.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void loanIdsKeepCountingAcrossCustomersAndRestarts() throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "APPLYLOAN 100 3 Savings");
		bank.processRequest(bob, "APPLYLOAN 200 4 Savings");
		assertEquals("SUCCESS: Loan application 3 is Pending",
				restart().processRequest(alice, "APPLYLOAN 300 5 Savings"));
	}

	@Test
	void customersOnlySeeTheirOwnLoans() throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "APPLYLOAN 100 3 Savings");
		bank.processRequest(bob, "APPLYLOAN 200 4 Savings");
		bank.processRequest(alice, "APPLYLOAN 300 5 Savings");
		assertEquals("1 | 100.00 | 3 months | 00000101 | Pending; 3 | 300.00 | 5 months | 00000101 | Pending",
				bank.processRequest(alice, "MYLOANS"));
		assertEquals("2 | 200.00 | 4 months | 00000201 | Pending", bank.processRequest(bob, "MYLOANS"));
	}

	@Test
	void noApplicationsYet() throws IOException {
		NewBank bank = bank();
		assertEquals("No loan applications", bank.processRequest(alice, "MYLOANS"));
		assertFalse(Files.exists(loansFile()));
	}

	// ---- limits and rules ----

	@ParameterizedTest
	@ValueSource(strings = {"100", "100.00", "1000", "999.99"})
	void amountsWithinTheLimitsAreAccepted(String amount) throws IOException {
		assertTrue(bank().processRequest(alice, "APPLYLOAN " + amount + " 12 Savings").startsWith("SUCCESS"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"99.99", "1000.01", "0", "5000"})
	void amountsOutsideTheLimitsAreRejected(String amount) throws IOException {
		assertEquals("FAIL: Loan amount must be between 100.00 and 1000.00",
				bank().processRequest(alice, "APPLYLOAN " + amount + " 12 Savings"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"-500", "abc", "500.001", "1e3", "£500"})
	void amountMustBeANumber(String amount) throws IOException {
		assertEquals("FAIL: Amount must be a positive number with at most 2 decimal places",
				bank().processRequest(alice, "APPLYLOAN " + amount + " 12 Savings"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"3", "24"})
	void termsWithinTheLimitsAreAccepted(String months) throws IOException {
		assertTrue(bank().processRequest(alice, "APPLYLOAN 500 " + months + " Savings").startsWith("SUCCESS"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"2", "25", "0", "-6", "6.5", "twelve", "9999"})
	void termsOutsideTheLimitsAreRejected(String months) throws IOException {
		assertEquals("FAIL: Term must be a whole number of months from 3 to 24",
				bank().processRequest(alice, "APPLYLOAN 500 " + months + " Savings"));
	}

	@Test
	void accountMustBelongToTheCustomer() throws IOException {
		assertEquals("FAIL: Account Investment not found", bank().processRequest(alice, "APPLYLOAN 500 12 Investment"));
	}

	@Test
	void accountMustBeActive() throws IOException {
		NewBank bank = bank();
		assertEquals("FAIL: Your Cheque account is InReview. Loans can only be paid into an Active account",
				bank.processRequest(alice, "APPLYLOAN 500 12 Cheque"));
		assertEquals("No loan applications", bank.processRequest(alice, "MYLOANS"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"APPLYLOAN", "APPLYLOAN 500", "APPLYLOAN 500 12", "APPLYLOAN 500 12 Savings extra"})
	void wrongFormatIsExplained(String request) throws IOException {
		assertEquals("FAIL: Type APPLYLOAN <Amount> <Months> <AccountType>, for example APPLYLOAN 500 12 Savings",
				bank().processRequest(alice, request));
	}

	@Test
	void myLoansTakesNoArguments() throws IOException {
		assertEquals("FAIL: Type MYLOANS", bank().processRequest(alice, "MYLOANS all"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"APPLYLOAN 500 12 Savings", "MYLOANS"})
	void staffCannotUseLoanCommands(String request) throws IOException {
		assertEquals("FAIL: Not a staff command. Type MENU to see the staff menu",
				bank().processRequest(staff, request));
	}

	// LOANOPERATIONS is handled by LoanClientOperations, alongside APPLYLOAN
	@Test
	void loanOperationsCommandReachesTheLoanClient() throws IOException {
		assertEquals("Invalid command. Please provide the correct number of arguments.",
				bank().processRequest(alice, "LOANOPERATIONS"));
	}

	// ---- saving and loading ----

	@Test
	void failedSaveKeepsNothing() throws IOException {
		NewBank bank = bank();
		Files.createDirectory(loansFile()); // saving now fails on every OS
		assertEquals("FAIL: Your details could not be saved, please try again later",
				bank.processRequest(alice, "APPLYLOAN 500 12 Savings"));
		assertEquals("No loan applications", bank.processRequest(alice, "MYLOANS"));
	}

	@Test
	void decisionsInTheFileAreShownToTheCustomer() throws IOException {
		// how the staff ticket's decisions will look once staff can make them
		bank();
		Files.writeString(loansFile(),
				"1,alice,500.00,500.00,0.05,12,00000101,APPROVED\n"
						+ "2,alice,800.00,800.00,0.05,24,00000101,REJECTED\n"
						+ "3,alice,100.00,100.00,0.05,3,00000101,PENDING\n");
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved; 2 | 800.00 | 24 months | 00000101 | Rejected; "
				+ "3 | 100.00 | 3 months | 00000101 | Pending", restart().processRequest(alice, "MYLOANS"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"1,alice,500.00,500.00,0.05,12,00000101", "1,nobody,500.00,500.00,0.05,12,00000101,PENDING",
			"1,alice,500.00,500.00,0.05,12,00000101,MAYBE", "x,alice,500.00,500.00,0.05,12,00000101,PENDING",
			"1,alice,500.001,500.00,0.05,12,00000101,PENDING", "1,alice,500.00,500.00,0.05,0,00000101,PENDING",
			"1,alice,500.00,500.00,0.05,12,ACC1,PENDING"})
	void damagedLoansFileIsNeverOverwritten(String line) throws IOException {
		bank();
		Files.writeString(loansFile(), line + "\n");
		NewBank bank = restart();
		assertEquals("FAIL: Loan data could not be loaded, so applications cannot be saved right now",
				bank.processRequest(alice, "APPLYLOAN 500 12 Savings"));
		assertEquals(line + "\n", Files.readString(loansFile()));
		// banking still works
		assertEquals("Savings: 50.0, Cheque: 0.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void duplicateLoanIdsMeanTheFileIsDamaged() throws IOException {
		bank();
		Files.writeString(loansFile(),
				"1,alice,500.00,500.00,0.05,12,00000101,PENDING\n" + "1,bob,200.00,200.00,0.05,6,00000201,PENDING\n");
		NewBank bank = restart();
		assertEquals("No loan applications", bank.processRequest(alice, "MYLOANS"));
		assertEquals("No loan applications", bank.processRequest(bob, "MYLOANS"));
	}

	// ---- the LoanService method APPLYLOAN uses ----

	@Test
	void serviceRejectsABadTermOrAccountWithoutAddingALoan() {
		newbank.server.loans.models.Customer carol = new newbank.server.loans.models.Customer(3L, "Carol", null,
				new ArrayList<>(), new ArrayList<>());
		LoanService service = new LoanService(new ArrayList<>(List.of(carol)));
		BigDecimal amount = new BigDecimal("500");
		BigDecimal rate = new BigDecimal("0.05");
		assertThrows(IllegalArgumentException.class, () -> service.newLoanRequest(carol, amount, rate, 0, "00000301"));
		assertThrows(IllegalArgumentException.class, () -> service.newLoanRequest(carol, amount, rate, 12, ""));
		assertTrue(carol.getLoanRequests().isEmpty());
		assertEquals(12, service.newLoanRequest(carol, amount, rate, 12, "00000301").getTermMonths());
	}
}