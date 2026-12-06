package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BankingRulesTest {

	@TempDir
	Path dir;

	private NewBank bank;
	private final CustomerID bhagy = new CustomerID("Bhagy");
	private final CustomerID christina = new CustomerID("Christina");
	private final CustomerID staff = new CustomerID("Staff");

	@BeforeEach
	void setUp() {
		bank = new NewBank(dir.resolve("customers.txt").toString());
	}

	private String accounts(CustomerID who) {
		return bank.processRequest(who, "SHOWMYACCOUNTS");
	}

	private String saved() throws Exception {
		return Files.readString(dir.resolve("customers.txt"));
	}

	// gives Bhagy an Active Cheque account, 00000102, with nothing in it
	private void openCheque() {
		assertEquals("SUCCESS", bank.processRequest(bhagy, "NEWACCOUNT Cheque"));
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVE 00000102"));
	}

	// checks a request fails with this reply and changes nothing, in memory or on
	// disk
	private void assertRefused(CustomerID who, String request, String reply) throws Exception {
		String before = accounts(bhagy) + " / " + accounts(christina);
		String disk = saved();
		assertEquals(reply, bank.processRequest(who, request));
		assertEquals(before, accounts(bhagy) + " / " + accounts(christina));
		assertEquals(disk, saved());
	}

	@Nested
	class Deposit {

		@Test
		void addsTheMoney() {
			assertEquals("SUCCESS: New balance is 1050.5", bank.processRequest(bhagy, "DEPOSIT Savings 50.50"));
		}

		@ParameterizedTest
		@ValueSource(strings = {"-50", "-0.01", "-1e3"})
		void negativeAmountIsRefused(String amount) throws Exception {
			assertRefused(bhagy, "DEPOSIT Savings " + amount,
					"FAIL: Amount must be a positive number with at most 2 decimal places");
		}

		@Test
		void zeroIsRefused() throws Exception {
			assertRefused(bhagy, "DEPOSIT Savings 0", "FAIL: Amount must be between 0.01 and 999999999999.99");
		}

		@Test
		void inactiveAccountIsRefused() throws Exception {
			bank.processRequest(staff, "SETSTATUS 00000101 Inactive");
			assertRefused(bhagy, "DEPOSIT Savings 10", "FAIL: Account must be Active");
		}

		@Test
		void closedAccountIsRefused() throws Exception {
			openCheque();
			bank.processRequest(staff, "SETSTATUS 00000102 Closed");
			assertRefused(bhagy, "DEPOSIT Cheque 10", "FAIL: Account must be Active");
		}
	}

	@Nested
	class Withdrawal {

		@Test
		void takesTheMoney() {
			assertEquals("SUCCESS: New balance is 900.0", bank.processRequest(bhagy, "WITHDRAW Savings 100"));
		}

		@Test
		void notEnoughMoneyIsRefused() throws Exception {
			assertRefused(bhagy, "WITHDRAW Savings 1000.01", "FAIL: Not enough money");
		}

		@ParameterizedTest
		@ValueSource(strings = {"-50", "-0.01"})
		void negativeAmountIsRefused(String amount) throws Exception {
			assertRefused(bhagy, "WITHDRAW Savings " + amount,
					"FAIL: Amount must be a positive number with at most 2 decimal places");
		}

		@Test
		void inactiveAccountIsRefused() throws Exception {
			bank.processRequest(staff, "SETSTATUS 00000101 Inactive");
			assertRefused(bhagy, "WITHDRAW Savings 10", "FAIL: Account must be Active");
		}

		@Test
		void closedAccountIsRefused() throws Exception {
			openCheque();
			bank.processRequest(staff, "SETSTATUS 00000102 Closed");
			assertRefused(bhagy, "WITHDRAW Cheque 10", "FAIL: Account must be Active");
		}
	}

	@Nested
	class TransferToAnotherCustomer {

		@Test
		void movesTheMoneyBetweenCustomers() {
			assertEquals("SUCCESS", bank.processRequest(bhagy, "TRANSFER Savings 00000201 250"));
			assertEquals("Savings: 750.0", accounts(bhagy));
			assertEquals("Savings: 1750.0", accounts(christina));
		}

		@Test
		void notEnoughMoneyIsRefused() throws Exception {
			assertRefused(bhagy, "TRANSFER Savings 00000201 1000.01", "FAIL: Not enough money");
		}

		@ParameterizedTest
		@ValueSource(strings = {"-250", "-0.01"})
		void negativeAmountIsRefused(String amount) throws Exception {
			assertRefused(bhagy, "TRANSFER Savings 00000201 " + amount,
					"FAIL: Amount must be a positive number with at most 2 decimal places");
		}

		@Test
		void inactiveSenderIsRefused() throws Exception {
			bank.processRequest(staff, "SETSTATUS 00000101 Inactive");
			assertRefused(bhagy, "TRANSFER Savings 00000201 10",
					"FAIL: Your Savings account is Inactive. Only Active accounts can send money");
		}

		@Test
		void inactiveReceiverCanStillBePaid() {
			bank.processRequest(staff, "SETSTATUS 00000201 Inactive");
			assertEquals("SUCCESS", bank.processRequest(bhagy, "TRANSFER Savings 00000201 10"));
			assertEquals("Savings: 1510.0", accounts(christina));
		}

		@Test
		void closedReceiverIsRefused() throws Exception {
			openCheque();
			bank.processRequest(staff, "SETSTATUS 00000102 Closed");
			assertRefused(christina, "TRANSFER Savings 00000102 10",
					"FAIL: The receiving account cannot receive money");
		}
	}

	@Nested
	class TransferBetweenOwnAccounts {

		@Test
		void movesTheMoneyBetweenTheCustomersAccounts() {
			openCheque();
			assertEquals("SUCCESS", bank.processRequest(bhagy, "TRANSFER Savings 00000102 400"));
			assertEquals("Savings: 600.0, Cheque: 400.0", accounts(bhagy));
		}

		@Test
		void notEnoughMoneyIsRefused() throws Exception {
			openCheque();
			assertRefused(bhagy, "TRANSFER Cheque 00000101 0.01", "FAIL: Not enough money");
		}

		@Test
		void sameAccountIsRefused() throws Exception {
			assertRefused(bhagy, "TRANSFER Savings 00000101 1",
					"FAIL: Source and receiving accounts must be different");
		}

		@Test
		void accountStillInReviewCannotBePaid() throws Exception {
			bank.processRequest(bhagy, "NEWACCOUNT Cheque");
			assertRefused(bhagy, "TRANSFER Savings 00000102 10", "FAIL: The receiving account cannot receive money");
		}
	}

	@Nested
	class LoanApproval {

		@Test
		void opensALoanAccountAndPaysTheMoneyIn() {
			assertEquals("SUCCESS: Loan application 1 is Pending",
					bank.processRequest(bhagy, "APPLYLOAN 500 12 Savings"));
			assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
			assertEquals("Savings: 1500.0, Loan: 525.0", accounts(bhagy));
			assertEquals("1 | 500.00 | 12 months | 00000101 | Approved", bank.processRequest(bhagy, "MYLOANS"));
		}

		@Test
		void inactivePayoutAccountStopsTheApproval() throws Exception {
			bank.processRequest(bhagy, "APPLYLOAN 500 12 Savings");
			bank.processRequest(staff, "SETSTATUS 00000101 Inactive");
			assertRefused(staff, "APPROVELOAN 1", "FAIL: Loan 1 can't be paid into account 00000101, because it is "
					+ "Inactive. Make it Active or reject the loan");
			assertEquals("1 | 500.00 | 12 months | 00000101 | Pending", bank.processRequest(bhagy, "MYLOANS"));
		}

		@Test
		void closedAccountCannotReceiveALoan() {
			openCheque();
			bank.processRequest(staff, "SETSTATUS 00000102 Closed");
			assertEquals("FAIL: Your Cheque account is Closed. Loans can only be paid into an Active account",
					bank.processRequest(bhagy, "APPLYLOAN 500 12 Cheque"));
		}

		@ParameterizedTest
		@ValueSource(strings = {"-500", "-0.01"})
		void negativeLoanAmountIsRefused(String amount) {
			assertEquals("FAIL: Amount must be a positive number with at most 2 decimal places",
					bank.processRequest(bhagy, "APPLYLOAN " + amount + " 12 Savings"));
		}
	}

	@Nested
	class Repayment {

		// Bhagy's loan 1 is approved: Savings 1500, Loan account 00000102 owes 525
		@BeforeEach
		void approveALoan() {
			bank.processRequest(bhagy, "APPLYLOAN 500 12 Savings");
			assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
		}

		@Test
		void transferAndCashRepayTheLoanUntilItIsRepaid() {
			assertEquals("SUCCESS: You now owe 425.0 on loan 1",
					bank.processRequest(bhagy, "TRANSFER Savings 00000102 100"));
			assertEquals("SUCCESS: You now owe 400.0 on loan 1", bank.processRequest(bhagy, "DEPOSIT Loan 25"));
			assertEquals("SUCCESS: Loan 1 is fully repaid",
					bank.processRequest(bhagy, "TRANSFER Savings 00000102 400"));
			assertEquals("Savings: 1000.0", accounts(bhagy));
			assertEquals("1 | 500.00 | 12 months | 00000101 | Repaid", bank.processRequest(bhagy, "MYLOANS"));
		}

		@Test
		void notEnoughMoneyIsRefused() throws Exception {
			bank.processRequest(bhagy, "WITHDRAW Savings 1450");
			assertRefused(bhagy, "TRANSFER Savings 00000102 100", "FAIL: Not enough money");
		}

		@ParameterizedTest
		@ValueSource(strings = {"TRANSFER Savings 00000102 -100", "DEPOSIT Loan -25"})
		void negativeAmountIsRefused(String request) throws Exception {
			assertRefused(bhagy, request, "FAIL: Amount must be a positive number with at most 2 decimal places");
		}

		@ParameterizedTest
		@ValueSource(strings = {"TRANSFER Savings 00000102 0", "DEPOSIT Loan 0"})
		void zeroIsRefused(String request) throws Exception {
			assertRefused(bhagy, request, "FAIL: Amount must be between 0.01 and 999999999999.99");
		}

		@Test
		void payingMoreThanIsOwedIsRefused() throws Exception {
			assertRefused(bhagy, "DEPOSIT Loan 525.01", "FAIL: That is more than the 525.0 owed on this loan");
		}

		@Test
		void inactiveSourceAccountIsRefused() throws Exception {
			bank.processRequest(staff, "SETSTATUS 00000101 Inactive");
			assertRefused(bhagy, "TRANSFER Savings 00000102 100",
					"FAIL: Your Savings account is Inactive. Only Active accounts can send money");
		}

		@Test
		void repaidLoanAccountIsClosedAndCannotBePaidAgain() throws Exception {
			bank.processRequest(bhagy, "DEPOSIT Loan 525");
			assertRefused(bhagy, "DEPOSIT Loan 1", "FAIL: This loan is already repaid");
		}
	}
}
