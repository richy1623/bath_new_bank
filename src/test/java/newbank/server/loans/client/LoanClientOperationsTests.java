package newbank.server.loans.client;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import newbank.server.loans.models.Customer;
import newbank.server.loans.models.LoanRequest;
import newbank.server.loans.services.LoanService;

public class LoanClientOperationsTests {

	private static final String INVALID_ARGS = "Invalid command. Please provide the correct number of arguments.";

	private static final String REQUEST_SUCCESS = "Operation processed successfully. Here are the details: ";

	private LoanClientOperations operations;
	private Customer alice;
	private newbank.server.Customer bankAlice;

	@BeforeEach
	public void setUp() {
		alice = new Customer(1L, "Alice Smith", "NI-AS-001", new ArrayList<>(), new ArrayList<>());
		bankAlice = new newbank.server.Customer(1, "Alice Smith", "PasswOrd1", "alice");

		// Approved and active
		alice.addLoanRequest(new LoanRequest(101L, alice, bd("1000.00"), bd("800.00"), bd("0.05"), true, true, false,
				new ArrayList<>()));
		// New request: pending, not approved, not active
		alice.addLoanRequest(new LoanRequest(102L, alice, bd("500.00"), bd("0.05")));
		// Fully paid: approved but closed
		alice.addLoanRequest(new LoanRequest(103L, alice, bd("2000.00"), bd("0.00"), bd("0.05"), false, true, false,
				new ArrayList<>()));
		// Rejected: not approved, not active, not pending
		alice.addLoanRequest(new LoanRequest(104L, alice, bd("3000.00"), bd("0.00"), bd("0.05"), false, false, false,
				new ArrayList<>()));

		operations = new LoanClientOperations(new ArrayList<>(List.of(alice)));
	}

	// --- Argument validation ---

	@Test
	public void processRejectsCommandWithOnlyKeyword() {
		assertEquals(INVALID_ARGS, operations.process(bankAlice, cmd("LOANOPERATIONS")));
	}

	@Test
	public void processRejectsCommandWithoutArgument() {
		assertEquals(INVALID_ARGS, operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive")));
	}

	@Test
	public void processRejectsEmptyCommand() {
		assertEquals(INVALID_ARGS, operations.process(bankAlice, new String[0]));
	}

	@ParameterizedTest
	@ValueSource(strings = {"delete", "ISACTIVE", "isactive", ""})
	public void processReportsUnknownOperation(String operation) {
		assertEquals("Unknown command: " + operation,
				operations.process(bankAlice, cmd("LOANOPERATIONS", operation, "101")));
	}

	// --- isActive ---

	@Test
	public void isActiveReportsActiveForApprovedOpenLoan() {
		assertEquals("Loan is active", operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "101")));
	}

	@Test
	public void isActiveReportsInactiveForPendingLoan() {
		assertEquals("Loan is inactive", operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "102")));
	}

	@Test
	public void isActiveReportsInactiveForClosedLoan() {
		assertEquals("Loan is inactive", operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "103")));
	}

	@Test
	public void isActiveReportsInactiveForRejectedLoan() {
		assertEquals("Loan is inactive", operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "104")));
	}

	@Test
	public void isActiveReportsInactiveForUnknownLoanId() {
		assertEquals("Loan is inactive", operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "999")));
	}

	@ParameterizedTest
	@ValueSource(strings = {"abc", "10.5", "", " 101"})
	public void isActiveReturnsErrorForNonNumericLoanId(String loanId) {
		String response = operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", loanId));
		assertTrue(response.startsWith("Error checking loan status: "), response);
	}

	@Test
	public void isActiveIgnoresExtraArguments() {
		assertEquals("Loan is active",
				operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "101", "extra")));
	}

	// --- request: success ---

	@Test
	public void requestReturnsSuccessMessageWithDetails() {
		String response = operations.process(bankAlice, cmd("LOANOPERATIONS", "request", "1000", "5"));
		assertTrue(response.startsWith(REQUEST_SUCCESS), response);
	}

	@Test
	public void requestAddsPendingLoanToCustomer() {
		operations.process(bankAlice, cmd("LOANOPERATIONS", "request", "1000", "5"));

		assertEquals(5, alice.getLoanRequests().size());
		LoanRequest loan = lastLoan(alice);
		assertSame(alice, loan.getCustomer());
		assertEquals(0, bd("1000").compareTo(loan.getRequestedAmount()));
		assertEquals(0, bd("1000").compareTo(loan.getCurrentDebt()));
		assertEquals(0, bd("5").compareTo(loan.getInterestRate()));
		assertTrue(loan.isPending());
		assertFalse(loan.isApproved());
		assertFalse(loan.isActive());
	}

	@Test
	public void requestAcceptsAmountWithPence() {
		operations.process(bankAlice, cmd("LOANOPERATIONS", "request", "1500.50", "4.5"));

		LoanRequest loan = lastLoan(alice);
		assertEquals(0, bd("1500.50").compareTo(loan.getRequestedAmount()));
		assertEquals(0, bd("4.5").compareTo(loan.getInterestRate()));
	}

	@Test
	public void requestedLoanIsReportedInactiveUntilApproved() {
		operations.process(bankAlice, cmd("LOANOPERATIONS", "request", "1000", "5"));
		String newId = String.valueOf(lastLoan(alice).getLoanRequestId());

		assertEquals("Loan is inactive", operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", newId)));
	}

	@Test
	public void requestOnlyAddsLoanToRequestingCustomer() {
		Customer bob = new Customer(2L, "Bob Jones", "NI-BJ-002", new ArrayList<>(), new ArrayList<>());
		LoanClientOperations twoCustomers = new LoanClientOperations(new ArrayList<>(List.of(alice, bob)));
		newbank.server.Customer bankBob = new newbank.server.Customer(2, "Bob Jones", "PasswOrd1", "bob");

		twoCustomers.process(bankBob, cmd("LOANOPERATIONS", "request", "750", "3"));

		assertEquals(1, bob.getLoanRequests().size());
		assertSame(bob, lastLoan(bob).getCustomer());
		assertEquals(4, alice.getLoanRequests().size());
	}

	@Test
	public void consecutiveRequestsGetDistinctIds() {
		operations.process(bankAlice, cmd("LOANOPERATIONS", "request", "1000", "5"));
		operations.process(bankAlice, cmd("LOANOPERATIONS", "request", "2000", "5"));

		assertUniqueLoanIds(alice);
	}

	@Test
	public void requestedLoanIdDoesNotCollideWithExistingIds() {
		// One existing loan with ID 2: a "count + 1" ID scheme would reuse it
		Customer dave = new Customer(4L, "Dave Brown", "NI-DB-004", new ArrayList<>(), new ArrayList<>());
		dave.addLoanRequest(new LoanRequest(2L, dave, bd("100.00"), bd("0.05")));
		LoanClientOperations daveOps = new LoanClientOperations(new ArrayList<>(List.of(dave)));

		daveOps.process(new newbank.server.Customer(4, "Dave Brown", "PasswOrd1", "dave"),
				cmd("LOANOPERATIONS", "request", "500", "5"));

		assertUniqueLoanIds(dave);
	}

	// --- request: invalid input (should return an error, not throw) ---

	@Test
	public void requestWithoutInterestRateIsRejectedAsInvalidArguments() {
		String response = assertDoesNotThrow(
				() -> operations.process(bankAlice, cmd("LOANOPERATIONS", "request", "1000")));
		assertEquals(INVALID_ARGS, response);
		assertEquals(4, alice.getLoanRequests().size());
	}

	@ParameterizedTest
	@ValueSource(strings = {"abc", "", "1,000", "0", "-100", "10.555"})
	public void requestRejectsInvalidAmount(String amount) {
		assertRequestRejected(bankAlice, amount, "5");
	}

	@ParameterizedTest
	@ValueSource(strings = {"abc", "", "0", "-1"})
	public void requestRejectsInvalidInterestRate(String interestRate) {
		assertRequestRejected(bankAlice, "1000", interestRate);
	}

	@Test
	public void requestRejectsUnknownCustomer() {
		newbank.server.Customer stranger = new newbank.server.Customer(99, "Stranger", "PasswOrd1", "stranger");
		assertRequestRejected(stranger, "1000", "5");
	}

	// --- studyCredit ---

	@Test
	public void studyCreditApprovesPendingLoan() {
		assertEquals("Study credit processed successfully for loan request ID: 102",
				operations.process(bankAlice, cmd("LOANOPERATIONS", "studyCredit", "102")));
		assertEquals("Loan is active", operations.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "102")));
	}

	@Test
	public void studyCreditRejectsLoanThatIsNotPending() {
		assertEquals("Error processing study credit: Loan is not pending",
				operations.process(bankAlice, cmd("LOANOPERATIONS", "studyCredit", "101")));
	}

	@Test
	public void studyCreditRejectsUnknownLoanId() {
		assertEquals("Error processing study credit: No loan was found with the given id",
				operations.process(bankAlice, cmd("LOANOPERATIONS", "studyCredit", "999")));
	}

	@Test
	public void studyCreditRejectsNonNumericLoanId() {
		String response = operations.process(bankAlice, cmd("LOANOPERATIONS", "studyCredit", "abc"));
		assertTrue(response.startsWith("Error processing study credit: "), response);
	}

	// --- Constructors ---

	@Test
	public void loanServiceConstructorDelegatesToGivenService() {
		Customer bob = new Customer(2L, "Bob Jones", "NI-BJ-002", new ArrayList<>(), new ArrayList<>());
		bob.addLoanRequest(new LoanRequest(201L, bob, bd("5000.00"), bd("4000.00"), bd("0.04"), true, true, false,
				new ArrayList<>()));
		LoanClientOperations withService = new LoanClientOperations(new LoanService(List.of(bob)));

		assertEquals("Loan is active", withService.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "201")));
		assertEquals("Loan is inactive", withService.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "101")));
	}

	@Test
	public void defaultConstructorUsesMockData() {
		LoanClientOperations withMockData = new LoanClientOperations();

		// Loan 99 is an approved, active loan in LoanMockData; loan 10 is a pending
		// request
		assertEquals("Loan is active", withMockData.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "99")));
		assertEquals("Loan is inactive", withMockData.process(bankAlice, cmd("LOANOPERATIONS", "isActive", "10")));
	}

	// --- Helpers ---

	private void assertRequestRejected(newbank.server.Customer customer, String amount, String interestRate) {
		String response = assertDoesNotThrow(
				() -> operations.process(customer, cmd("LOANOPERATIONS", "request", amount, interestRate)));
		assertFalse(response.startsWith(REQUEST_SUCCESS), response);
		assertEquals(4, alice.getLoanRequests().size());
	}

	private static void assertUniqueLoanIds(Customer customer) {
		long distinct = customer.getLoanRequests().stream().map(LoanRequest::getLoanRequestId).distinct().count();
		assertEquals(customer.getLoanRequests().size(), distinct, "Duplicate loan IDs");
	}

	private static LoanRequest lastLoan(Customer customer) {
		List<LoanRequest> loans = customer.getLoanRequests();
		return loans.get(loans.size() - 1);
	}

	private static String[] cmd(String... parts) {
		return parts;
	}

	private static BigDecimal bd(String value) {
		return new BigDecimal(value);
	}
}
