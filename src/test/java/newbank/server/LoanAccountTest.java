package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

import newbank.server.loans.models.LoanRequest;
import newbank.server.loans.services.LoanService;

class LoanAccountTest {

	private static final JsonMapper MAPPER = JsonMapper.builder().addModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

	@TempDir
	Path dir;

	private final CustomerID alice = new CustomerID("alice");
	private final CustomerID bob = new CustomerID("bob");
	private final CustomerID staff = new CustomerID("Staff");
	private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC);

	private Path customersFile() {
		return dir.resolve("customers.json");
	}

	private Path loansFile() {
		return dir.resolve("loans_database.txt");
	}

	private NewBank restart() {
		return new NewBank(customersFile().toString(), clock);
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

	// Alice has an Active Savings (00000101) with 50 in it; she applies for loan 1
	// (500 over 12 months into Savings). Bob has an Active Savings (00000201).
	private NewBank bank() throws IOException {
		Customer aliceCustomer = customer(1, "alice", "PasswOrd1",
				List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE)));
		Customer bobCustomer = customer(2, "bob", "PasswOrd1",
				List.of(account("Savings", 0.0, "00000201", Account.Status.ACTIVE)));
		NewBank bank = bankWithCustomers(aliceCustomer, bobCustomer);
		assertEquals("SUCCESS: Loan application 1 is Pending", bank.processRequest(alice, "APPLYLOAN 500 12 Savings"));
		return bank;
	}

	// ---- approval opens a Loan account and pays the money in ----

	@Test
	void approvalOpensALoanAccountAndPaysTheMoneyIn() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("Savings: 550.0, Loan: 525.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void loanAccountShowsItsRateAndTerm() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		assertEquals("Savings | 00000101 | Active | 550.0; Loan | 00000102 | Active | 525.0 | 5% a year | 12 months",
				bank.processRequest(alice, "SHOWACCOUNTDETAILS"));
	}

	@Test
	void payoutIsATransactionOnTheChosenAccount() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		assertEquals("500.0 | 2026-11-30 | Loan 1", bank.processRequest(alice, "SHOWACTIVITY Savings"));
		assertEquals("525.0 | 2026-11-30 | Loan 1", bank.processRequest(alice, "SHOWACTIVITY Loan"));
	}

	@ParameterizedTest
	@CsvSource({"500, 12, 525.0", "500, 6, 512.5", "100, 3, 101.25", "1000, 24, 1100.0", "333.33, 7, 343.05"})
	void amountOwedIsTheAmountPlusFivePercentAYear(String amount, String months, String owed) throws IOException {
		bankWithCustomers(
				customer(1, "alice", "PasswOrd1", List.of(account("Savings", 0.0, "00000101", Account.Status.ACTIVE))));
		NewBank bank = restart();
		bank.processRequest(alice, "APPLYLOAN " + amount + " " + months + " Savings");
		bank.processRequest(staff, "APPROVELOAN 1");
		assertTrue(bank.processRequest(alice, "SHOWMYACCOUNTS").endsWith("Loan: " + owed),
				bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void everythingSurvivesARestart() throws IOException {
		bank().processRequest(staff, "APPROVELOAN 1");
		NewBank restarted = restart();
		assertEquals("Savings | 00000101 | Active | 550.0; Loan | 00000102 | Active | 525.0 | 5% a year | 12 months",
				restarted.processRequest(alice, "SHOWACCOUNTDETAILS"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved", restarted.processRequest(alice, "MYLOANS"));
		assertEquals("1,alice,500.00,525.00,0.05,12,00000101,APPROVED,00000102", Files.readString(loansFile()).trim());
	}

	@Test
	void eachApprovedLoanGetsItsOwnLoanAccount() throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "APPLYLOAN 200 6 Savings");
		bank.processRequest(staff, "APPROVELOAN 1");
		bank.processRequest(staff, "APPROVELOAN 2");
		assertEquals("Savings: 750.0, Loan: 525.0, Loan: 205.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertTrue(bank.processRequest(alice, "SHOWACCOUNTDETAILS")
				.endsWith("Loan | 00000103 | Active | 205.0 | 5% a year | 6 months"));
	}

	@Test
	void rejectingOpensNoAccountAndPaysNothing() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "REJECTLOAN 1");
		assertEquals("Savings: 50.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void otherCustomersAreNotTouched() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		assertEquals("Savings | 00000201 | Active | 0.0", bank.processRequest(bob, "SHOWACCOUNTDETAILS"));
	}

	// ---- the payout account must still be usable ----

	@ParameterizedTest
	@CsvSource({"Inactive, Inactive", "InReview, InReview"})
	void payoutAccountThatIsNoLongerActiveStopsTheApproval(String status, String shown) throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "SETSTATUS 00000101 " + status);
		assertEquals("FAIL: Loan 1 can't be paid into account 00000101, because it is " + shown
				+ ". Make it Active or reject the loan", bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Pending", bank.processRequest(alice, "MYLOANS"));
		assertEquals("Savings: 50.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void payoutAccountThatNoLongerExistsStopsTheApproval() throws IOException {
		// a loan saved for an account Alice doesn't have
		bankWithCustomers(customer(1, "alice", "PasswOrd1",
				List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE))));
		Files.writeString(loansFile(), "1,alice,500.00,500.00,0.05,12,00000109,PENDING,\n");
		NewBank bank = restart();
		assertEquals("FAIL: Loan 1 can't be paid into account 00000109, because it no longer exists. "
				+ "Reject the loan instead", bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("SUCCESS", bank.processRequest(staff, "REJECTLOAN 1"));
	}

	// ---- money owed can't be spent (repayments are in LoanRepaymentTest) ----

	@Test
	void loanAccountsCannotSendMoney() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		assertEquals("FAIL: Loan accounts can't be used to send money",
				bank.processRequest(alice, "TRANSFER Loan 00000201 10"));
		assertEquals("Savings: 550.0, Loan: 525.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void loanAccountsCannotBeWithdrawnFrom() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		assertEquals("FAIL: Loan accounts can't be used for withdrawals",
				bank.processRequest(alice, "WITHDRAW loan 10"));
		assertEquals("Savings: 550.0, Loan: 525.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void loansCannotBePaidIntoALoanAccount() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "APPROVELOAN 1");
		assertEquals("FAIL: Loans can't be paid into a Loan account",
				bank.processRequest(alice, "APPLYLOAN 100 3 Loan"));
	}

	@Test
	void customersCannotOpenALoanAccountThemselves() throws IOException {
		assertEquals("FAIL: Account type must be Savings, Cheque or Investment",
				bank().processRequest(alice, "NEWACCOUNT Loan"));
	}

	// ---- failed saves undo everything ----

	@Test
	void failedCustomersSaveUndoesTheApproval() throws IOException {
		NewBank bank = bank();
		Files.delete(customersFile());
		Files.createDirectory(customersFile()); // saving customers now fails on every OS
		assertEquals("FAIL: Your details could not be saved, please try again later",
				bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("Savings: 50.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Pending", bank.processRequest(alice, "MYLOANS"));
		assertEquals("No transactions", bank.processRequest(alice, "SHOWACTIVITY Savings"));
	}

	@Test
	void failedLoansSaveUndoesTheApprovalInBothFiles() throws IOException {
		NewBank bank = bank();
		HashMap<String, Customer> customersBefore = new CustomerDatabase(customersFile().toString()).load();
		Files.delete(loansFile());
		Files.createDirectory(loansFile()); // saving loans now fails on every OS
		assertEquals("FAIL: Your details could not be saved, please try again later",
				bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("Savings: 50.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Pending", bank.processRequest(alice, "MYLOANS"));
		// the customers file was saved with the Loan account, then saved again without
		HashMap<String, Customer> customersAfter = new CustomerDatabase(customersFile().toString()).load();
		assertEquals(MAPPER.writeValueAsString(customersBefore), MAPPER.writeValueAsString(customersAfter));
	}

	// ---- the loans file ----

	@Test
	void loansSavedBeforeLoanAccountsStillLoad() throws IOException {
		bankWithCustomers(customer(1, "alice", "PasswOrd1",
				List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE))));
		Files.writeString(loansFile(), "1,alice,500.00,500.00,0.05,12,00000101,APPROVED\n"
				+ "2,alice,300.00,300.00,0.05,6,00000101,PENDING\n");
		NewBank bank = restart();
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved; 2 | 300.00 | 6 months | 00000101 | Pending",
				bank.processRequest(alice, "MYLOANS"));
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 2"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"1,alice,500.00,500.00,0.05,12,00000101,PENDING,00000102",
			"1,alice,500.00,525.00,0.05,12,00000101,APPROVED,LOAN1",
			"1,alice,500.00,500.00,0.05,12,00000101,REJECTED,00000102"})
	void loanAccountOnlyBelongsToAnApprovedLoan(String line) throws IOException {
		bankWithCustomers(customer(1, "alice", "PasswOrd1",
				List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE))));
		Files.writeString(loansFile(), line + "\n");
		assertEquals("FAIL: Loan data could not be loaded, so applications cannot be saved right now",
				restart().processRequest(alice, "APPLYLOAN 100 3 Savings"));
	}

	// ---- LoanService.amountOwed() and LoanRequest ----

	@Test
	void amountOwedLeavesTheLoanUnchanged() {
		newbank.server.loans.models.Customer carol = new newbank.server.loans.models.Customer(3L, "Carol", null,
				new ArrayList<>(), new ArrayList<>());
		LoanService service = new LoanService(new ArrayList<>(List.of(carol)));
		LoanRequest loan = service.newLoanRequest(carol, new BigDecimal("500"), new BigDecimal("0.05"), 6, "00000301");
		assertEquals(new BigDecimal("512.50"), service.amountOwed(loan));
		assertEquals(new BigDecimal("500.00"), loan.getCurrentDebt());
	}

	@Test
	void undoDecisionAlsoClearsTheLoanAccount() {
		newbank.server.loans.models.Customer carol = new newbank.server.loans.models.Customer(3L, "Carol", null,
				new ArrayList<>(), new ArrayList<>());
		LoanService service = new LoanService(new ArrayList<>(List.of(carol)));
		LoanRequest loan = service.newLoanRequest(carol, new BigDecimal("500"), new BigDecimal("0.05"), 12, "00000301");
		service.studyCredit(loan.getLoanRequestId());
		loan.startLoan(new BigDecimal("525.00"), "00000302");
		loan.undoDecision();
		assertTrue(loan.isPending());
		assertNull(loan.getLoanAccountNumber());
		assertEquals(new BigDecimal("500.00"), loan.getCurrentDebt());
	}
}