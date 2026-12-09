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
import org.junit.jupiter.params.provider.ValueSource;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

import newbank.server.loans.models.LoanPayment;
import newbank.server.loans.models.LoanRequest;
import newbank.server.loans.services.LoanService;

class LoanRepaymentTest {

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

	// Alice has an Active Savings (00000101) with 50 in it. Her loan 1 (500 over
	// 12 months) is approved, so Savings has 550 and Loan account 00000102 owes
	// 525. Bob has an Active Savings (00000201) with 100 in it.
	private NewBank bank() throws IOException {
		Customer aliceCustomer = customer(1, "alice", "PasswOrd1",
				List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE)));
		Customer bobCustomer = customer(2, "bob", "PasswOrd1",
				List.of(account("Savings", 100.0, "00000201", Account.Status.ACTIVE)));
		NewBank bank = bankWithCustomers(aliceCustomer, bobCustomer);
		bank.processRequest(alice, "APPLYLOAN 500 12 Savings");
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
		return bank;
	}

	// ---- repaying by TRANSFER ----

	@Test
	void transferIntoTheLoanAccountRepaysPartOfTheLoan() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS: You now owe 425.0 on loan 1",
				bank.processRequest(alice, "TRANSFER Savings 00000102 100"));
		assertEquals("Savings: 450.0, Loan: 425.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved", bank.processRequest(alice, "MYLOANS"));
	}

	@Test
	void repaymentIsATransactionOnBothAccounts() throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "TRANSFER Savings 00000102 100");
		assertEquals("500.0 | 2026-11-30 | Loan 1; -100.0 | 2026-11-30 | 00000102",
				bank.processRequest(alice, "SHOWACTIVITY Savings"));
		assertEquals("525.0 | 2026-11-30 | Loan 1; -100.0 | 2026-11-30 | 00000101",
				bank.processRequest(alice, "SHOWACTIVITY Loan"));
	}

	@Test
	void repaymentsSurviveARestart() throws IOException {
		bank().processRequest(alice, "TRANSFER Savings 00000102 100.50");
		NewBank restarted = restart();
		assertEquals("Savings: 449.5, Loan: 424.5", restarted.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("1,alice,500.00,424.50,0.05,12,00000101,APPROVED,00000102", Files.readString(loansFile()).trim());
		assertEquals("SUCCESS: You now owe 400.0 on loan 1",
				restarted.processRequest(alice, "TRANSFER Savings 00000102 24.50"));
	}

	// ---- repaying by DEPOSIT (cash) ----

	@Test
	void depositIntoTheLoanAccountRepaysWithCash() throws IOException {
		NewBank bank = bank();
		assertEquals("SUCCESS: You now owe 500.0 on loan 1", bank.processRequest(alice, "DEPOSIT loan 25"));
		assertEquals("Savings: 550.0, Loan: 500.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("525.0 | 2026-11-30 | Loan 1; -25.0 | 2026-11-30 | Repayment",
				bank.processRequest(alice, "SHOWACTIVITY Loan"));
	}

	@Test
	void depositRepaysTheOldestOpenLoan() throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "APPLYLOAN 200 6 Savings");
		bank.processRequest(staff, "APPROVELOAN 2");
		bank.processRequest(alice, "DEPOSIT Loan 25");
		assertEquals("Savings: 750.0, Loan: 500.0, Loan: 205.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		// a transfer picks a specific Loan account by its number
		bank.processRequest(alice, "TRANSFER Savings 00000103 5");
		assertEquals("Savings: 745.0, Loan: 500.0, Loan: 200.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	// ---- fully repaid ----

	@Test
	void payingTheLastPennyClosesTheLoanAccountAndShowsRepaid() throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "DEPOSIT Loan 25");
		assertEquals("SUCCESS: Loan 1 is fully repaid", bank.processRequest(alice, "TRANSFER Savings 00000102 500"));
		assertEquals("Savings: 50.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("Savings | 00000101 | Active | 50.0; Loan | 00000102 | Closed | 0.0 | 5% a year | 12 months",
				bank.processRequest(alice, "SHOWACCOUNTDETAILS"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Repaid", bank.processRequest(alice, "MYLOANS"));
	}

	@Test
	void repaidLoanSurvivesARestart() throws IOException {
		bank().processRequest(alice, "DEPOSIT Loan 525");
		NewBank restarted = restart();
		assertEquals("1 | 500.00 | 12 months | 00000101 | Repaid", restarted.processRequest(alice, "MYLOANS"));
		assertEquals("Savings: 550.0", restarted.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("1,alice,500.00,0.00,0.05,12,00000101,REPAID,00000102", Files.readString(loansFile()).trim());
	}

	@ParameterizedTest
	@ValueSource(strings = {"DEPOSIT Loan 1", "TRANSFER Savings 00000102 1"})
	void repaidLoanCannotBePaidAgain(String request) throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "DEPOSIT Loan 525");
		assertEquals("FAIL: This loan is already repaid", bank.processRequest(alice, request));
		assertEquals("Savings: 550.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void fullCycleApplyApproveRepay() throws IOException {
		bankWithCustomers(
				customer(1, "carol", "PasswOrd1", List.of(account("Cheque", 0.0, "00000101", Account.Status.ACTIVE))));
		NewBank bank = restart();
		CustomerID carol = new CustomerID("carol");
		assertEquals("SUCCESS: Loan application 1 is Pending", bank.processRequest(carol, "APPLYLOAN 100 3 Cheque"));
		assertEquals("1 | carol | 100.00 | 3 months | 00000101", bank.processRequest(staff, "PENDINGLOANS"));
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("Cheque: 100.0, Loan: 101.25", bank.processRequest(carol, "SHOWMYACCOUNTS"));
		bank.processRequest(carol, "DEPOSIT Cheque 1.25");
		assertEquals("SUCCESS: You now owe 51.25 on loan 1", bank.processRequest(carol, "TRANSFER Cheque 00000102 50"));
		assertEquals("SUCCESS: Loan 1 is fully repaid", bank.processRequest(carol, "TRANSFER Cheque 00000102 51.25"));
		assertEquals("Cheque: 0.0", bank.processRequest(carol, "SHOWMYACCOUNTS"));
		assertEquals("1 | 100.00 | 3 months | 00000101 | Repaid", bank.processRequest(carol, "MYLOANS"));
	}

	// ---- rules ----

	@ParameterizedTest
	@ValueSource(strings = {"DEPOSIT Loan 525.01", "TRANSFER Savings 00000102 526"})
	void payingMoreThanIsOwedIsRefused(String request) throws IOException {
		NewBank bank = bank();
		assertEquals("FAIL: That is more than the 525.0 owed on this loan", bank.processRequest(alice, request));
		assertEquals("Savings: 550.0, Loan: 525.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void repayingFromTooLittleMoneyIsRefused() throws IOException {
		NewBank bank = bank();
		bank.processRequest(alice, "WITHDRAW Savings 500");
		assertEquals("FAIL: Not enough money", bank.processRequest(alice, "TRANSFER Savings 00000102 100"));
		assertEquals("Savings: 50.0, Loan: 525.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void onlyTheOwnerCanRepay() throws IOException {
		NewBank bank = bank();
		assertEquals("FAIL: You can only repay your own loans",
				bank.processRequest(bob, "TRANSFER Savings 00000102 10"));
		assertEquals("Savings: 100.0", bank.processRequest(bob, "SHOWMYACCOUNTS"));
		assertEquals("Savings: 550.0, Loan: 525.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
	}

	@Test
	void sourceAccountMustBeActive() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "SETSTATUS 00000101 Inactive");
		assertEquals("FAIL: Your Savings account is Inactive. Only Active accounts can send money",
				bank.processRequest(alice, "TRANSFER Savings 00000102 10"));
	}

	@Test
	void loanAccountMustBeActive() throws IOException {
		NewBank bank = bank();
		bank.processRequest(staff, "SETSTATUS 00000102 Inactive");
		assertEquals("FAIL: This Loan account is Inactive, so it can't be repaid right now",
				bank.processRequest(alice, "DEPOSIT Loan 10"));
	}

	@Test
	void customerWithoutALoanAccountGetsNotFound() throws IOException {
		assertEquals("FAIL: Account Loan not found", bank().processRequest(bob, "DEPOSIT Loan 10"));
	}

	@Test
	void withdrawingFromALoanAccountIsStillRefused() throws IOException {
		assertEquals("FAIL: Loan accounts can't be used for withdrawals",
				bank().processRequest(alice, "WITHDRAW Loan 10"));
	}

	// ---- failed saves undo everything ----

	@Test
	void failedCustomersSaveUndoesTheRepayment() throws IOException {
		NewBank bank = bank();
		Files.delete(customersFile());
		Files.createDirectory(customersFile()); // saving customers now fails on every OS
		assertEquals("FAIL: Your details could not be saved, please try again later",
				bank.processRequest(alice, "TRANSFER Savings 00000102 525"));
		assertEquals("Savings: 550.0, Loan: 525.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved", bank.processRequest(alice, "MYLOANS"));
	}

	@Test
	void failedLoansSaveUndoesTheRepaymentInBothFiles() throws IOException {
		NewBank bank = bank();
		HashMap<String, Customer> customersBefore = new CustomerDatabase(customersFile().toString()).load();
		Files.delete(loansFile());
		Files.createDirectory(loansFile()); // saving loans now fails on every OS
		assertEquals("FAIL: Your details could not be saved, please try again later",
				bank.processRequest(alice, "DEPOSIT Loan 525"));
		assertEquals("Savings: 550.0, Loan: 525.0", bank.processRequest(alice, "SHOWMYACCOUNTS"));
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved", bank.processRequest(alice, "MYLOANS"));
		HashMap<String, Customer> customersAfter = new CustomerDatabase(customersFile().toString()).load();
		assertEquals(MAPPER.writeValueAsString(customersBefore), MAPPER.writeValueAsString(customersAfter));
		// once saving works again, the repayment goes through
		Files.delete(loansFile());
		assertEquals("SUCCESS: Loan 1 is fully repaid", bank.processRequest(alice, "DEPOSIT Loan 525"));
	}

	// ---- the loans file ----

	@ParameterizedTest
	@ValueSource(strings = {"1,alice,500.00,10.00,0.05,12,00000101,REPAID,00000102"})
	void repaidLoanThatStillOwesMeansTheFileIsDamaged(String line) throws IOException {
		bankWithCustomers(customer(1, "alice", "PasswOrd1",
				List.of(account("Savings", 50.0, "00000101", Account.Status.ACTIVE))));
		Files.writeString(loansFile(), line + "\n");
		assertEquals("No loan applications", restart().processRequest(alice, "MYLOANS"));
	}

	// ---- LoanRequest.undoPayment() ----

	@Test
	void undoPaymentPutsTheDebtBack() {
		newbank.server.loans.models.Customer carol = new newbank.server.loans.models.Customer(3L, "Carol", null,
				new ArrayList<>(), new ArrayList<>());
		LoanService service = new LoanService(new ArrayList<>(List.of(carol)));
		LoanRequest loan = service.newLoanRequest(carol, new BigDecimal("500"), new BigDecimal("0.05"), 12, "00000301");
		service.studyCredit(loan.getLoanRequestId());
		LoanPayment payment = service.makePayment(loan.getLoanRequestId(), new BigDecimal("500"),
				new newbank.server.loans.models.Account(null, carol, new BigDecimal("500")));
		assertFalse(loan.isActive());
		loan.undoPayment(payment);
		assertTrue(loan.isActive());
		assertEquals(new BigDecimal("500.00"), loan.getCurrentDebt());
		assertTrue(loan.getLoanPayments().isEmpty());
	}
}