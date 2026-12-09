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

import newbank.server.loans.models.LoanRequest;
import newbank.server.loans.services.LoanService;

class StaffLoanReviewTest {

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

	private NewBank restart() {
		return new NewBank(customersFile().toString());
	}

	// Alice applied for loans 1 and 3 into Savings (00000101); Bob applied for
	// loan 2 into Savings (00000201)
	private NewBank bank() throws IOException {
		Customer aliceCustomer = customer(1, "alice", "PasswOrd1",
				List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE)));
		Customer bobCustomer = customer(2, "bob", "PasswOrd1",
				List.of(account("Savings", 0.0, "00000201", Account.Status.ACTIVE)));
		NewBank bank = bankWithCustomers(aliceCustomer, bobCustomer);
		bank.processRequest(alice, "APPLYLOAN 500 12 Savings");
		bank.processRequest(bob, "APPLYLOAN 200 6 Savings");
		bank.processRequest(alice, "APPLYLOAN 100 3 Savings");
		return bank;
	}

	// ---- PENDINGLOANS ----

	@Test
	void pendingLoansListsEveryPendingApplicationOldestFirst() throws IOException {
		assertEquals("1 | alice | 500.00 | 12 months | 00000101; 2 | bob | 200.00 | 6 months | 00000201; "
				+ "3 | alice | 100.00 | 3 months | 00000101", bank().processRequest(staff, "PENDINGLOANS"));
	}

	@Test
	void decidedLoansLeaveTheList() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		bank.processRequest(staff, "REJECTLOAN 2");
		assertEquals("3 | alice | 100.00 | 3 months | 00000101", bank.processRequest(staff, "PENDINGLOANS"));
		bank.processRequest(staff, "APPROVELOAN 3");
		assertEquals("No pending loans", bank.processRequest(staff, "PENDINGLOANS"));
	}

	@Test
	void noLoansAtAll() throws IOException {
		bankWithCustomers(
				customer(1, "alice", "pw", List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE))));
		assertEquals("No pending loans", restart().processRequest(staff, "PENDINGLOANS"));
	}

	@Test
	void pendingLoansTakesNoArguments() throws IOException {
		assertEquals("FAIL: Type PENDINGLOANS", bank().processRequest(staff, "PENDINGLOANS all"));
	}

	// ---- approving and rejecting; the customer sees the decision ----

	@Test
	void approvedLoanShowsAsApprovedToTheCustomer() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved; 3 | 100.00 | 3 months | 00000101 | Pending",
				bank.processRequest(alice, "MYLOANS"));
	}

	@Test
	void rejectedLoanShowsAsRejectedToTheCustomer() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS", bank.processRequest(staff, "REJECTLOAN 2"));
		assertEquals("2 | 200.00 | 6 months | 00000201 | Rejected", bank.processRequest(bob, "MYLOANS"));
	}

	@Test
	void decisionsSurviveARestart() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		bank.processRequest(staff, "REJECTLOAN 3");
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved; 3 | 100.00 | 3 months | 00000101 | Rejected",
				restart().processRequest(alice, "MYLOANS"));
		String saved = Files.readString(loansFile());
		// approving opens Loan account 00000102 and owes 5% a year (see
		// LoanAccountTest)
		assertTrue(saved.contains("1,alice,500.00,525.00,0.05,12,00000101,APPROVED,00000102"));
		assertTrue(saved.contains("3,alice,100.00,100.00,0.05,3,00000101,REJECTED,"));
	}

	@Test
	void customerCanApplyAgainAfterARejection() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "REJECTLOAN 2");
		assertEquals("SUCCESS: Loan application 4 is Pending", bank.processRequest(bob, "APPLYLOAN 150 6 Savings"));
	}

	// ---- rules ----

	@ParameterizedTest
	@ValueSource(strings = {"APPROVELOAN", "REJECTLOAN"})
	void onlyPendingLoansCanBeDecided(String command) throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		bank.processRequest(staff, "REJECTLOAN 2");
		assertEquals("FAIL: Loan 1 is Approved. Only Pending loans can be approved or rejected",
				bank.processRequest(staff, command + " 1"));
		assertEquals("FAIL: Loan 2 is Rejected. Only Pending loans can be approved or rejected",
				bank.processRequest(staff, command + " 2"));
		assertEquals("2 | 200.00 | 6 months | 00000201 | Rejected", bank.processRequest(bob, "MYLOANS"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"99", "0", "abc", "-1", "1.5", "99999999999999999999"})
	void unknownLoanIsRejected(String id) throws IOException {
		assertEquals("FAIL: Loan " + id + " not found", bank().processRequest(staff, "APPROVELOAN " + id));
	}

	@ParameterizedTest
	@ValueSource(strings = {"APPROVELOAN", "REJECTLOAN", "APPROVELOAN 1 2", "REJECTLOAN 1 extra"})
	void wrongFormatIsExplained(String request) throws IOException {
		String command = request.split(" ")[0];
		assertEquals("FAIL: Type " + command + " <LoanId>, for example " + command + " 1",
				bank().processRequest(staff, request));
	}

	@ParameterizedTest
	@ValueSource(strings = {"APPROVELOAN 1", "REJECTLOAN 1"})
	void failedSaveLeavesTheLoanPending(String request) throws IOException {
		NewBank bank = bank();
		Files.delete(loansFile());
		Files.createDirectory(loansFile()); // saving now fails on every OS
		assertEquals("FAIL: Your details could not be saved, please try again later",
				bank.processRequest(staff, request));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Pending; 3 | 100.00 | 3 months | 00000101 | Pending",
				bank.processRequest(alice, "MYLOANS"));
		assertTrue(bank.processRequest(staff, "PENDINGLOANS").startsWith("1 | alice"));
	}

	@Test
	void damagedLoansFileMeansNoDecisions() throws IOException {
		bank();
		Files.writeString(loansFile(), "this line is broken\n");
		NewBank bank = restart();
		assertEquals("No pending loans", bank.processRequest(staff, "PENDINGLOANS"));
		assertEquals("FAIL: Loan 1 not found", bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("this line is broken\n", Files.readString(loansFile()));
	}

	// ---- customers can't review loans ----

	@ParameterizedTest
	@ValueSource(strings = {"PENDINGLOANS", "APPROVELOAN 1", "REJECTLOAN 1"})
	void customersCannotReviewLoans(String request) throws IOException {
		NewBank bank = bank();
		assertEquals("FAIL: Only staff can review loans", bank.processRequest(alice, request));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Pending; 3 | 100.00 | 3 months | 00000101 | Pending",
				bank.processRequest(alice, "MYLOANS"));
	}

	// ---- the LoanService and LoanRequest methods the commands use ----

	@Test
	void serviceRejectsOnlyPendingLoans() {
		newbank.server.loans.models.Customer carol = new newbank.server.loans.models.Customer(3L, "Carol", null,
				new ArrayList<>(), new ArrayList<>());
		LoanService service = new LoanService(new ArrayList<>(List.of(carol)));
		LoanRequest loan = service.newLoanRequest(carol, new BigDecimal("500"), new BigDecimal("0.05"), 12, "00000301");
		service.rejectLoan(loan.getLoanRequestId());
		assertFalse(loan.isPending());
		assertFalse(loan.isApproved());
		assertFalse(loan.isActive());
		assertThrows(IllegalArgumentException.class, () -> service.rejectLoan(loan.getLoanRequestId()));
		assertThrows(IllegalArgumentException.class, () -> service.studyCredit(loan.getLoanRequestId()));
		assertThrows(IllegalArgumentException.class, () -> service.rejectLoan(99L));
	}

	@Test
	void undoDecisionPutsALoanBackToPending() {
		newbank.server.loans.models.Customer carol = new newbank.server.loans.models.Customer(3L, "Carol", null,
				new ArrayList<>(), new ArrayList<>());
		LoanService service = new LoanService(new ArrayList<>(List.of(carol)));
		LoanRequest loan = service.newLoanRequest(carol, new BigDecimal("500"), new BigDecimal("0.05"), 12, "00000301");
		service.studyCredit(loan.getLoanRequestId());
		loan.undoDecision();
		assertTrue(loan.isPending());
		assertFalse(loan.isApproved());
		assertFalse(loan.isActive());
	}
}