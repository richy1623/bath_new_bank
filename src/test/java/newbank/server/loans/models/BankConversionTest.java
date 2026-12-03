package newbank.server.loans.models;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import newbank.server.loans.services.LoanService;

class BankConversionTest {

	private static BigDecimal bd(String value) {
		return new BigDecimal(value);
	}

	private static newbank.server.Customer bankCustomer() {
		newbank.server.Customer carol = new newbank.server.Customer(5, "Carol Test", "pw", "carol");
		carol.addAccount(new newbank.server.Account("Savings", 100.5));
		carol.addAccount(new newbank.server.Account("Cheque", 0.0));
		return carol;
	}

	@Test
	void customerCopiesTheIdNameAndEveryAccount() {
		Customer carol = new Customer(bankCustomer());
		assertEquals(5L, carol.getCustomerId());
		assertEquals("Carol Test", carol.getName());
		assertNull(carol.getNationalId());
		assertEquals(2, carol.getAccounts().size());
		assertEquals(bd("100.50"), carol.getAccounts().get(0).getBalance());
		assertEquals(bd("0.00"), carol.getAccounts().get(1).getBalance());
	}

	@Test
	void copiedAccountsPointBackToTheSameCustomer() {
		Customer carol = new Customer(bankCustomer());
		for (Account account : carol.getAccounts()) {
			assertSame(carol, account.getCustomer());
		}
	}

	@Test
	void customerStartsWithNoLoansAndCanBeGivenOne() {
		Customer carol = new Customer(new newbank.server.Customer(6, "Dan", "pw", "dan"));
		assertTrue(carol.getAccounts().isEmpty());
		assertTrue(carol.getLoanRequests().isEmpty());
		LoanRequest loan = new LoanRequest(1L, carol, bd("200"), bd("200"), bd("0.05"));
		carol.addLoanRequest(loan);
		assertEquals(List.of(loan), carol.getLoanRequests());
	}

	@Test
	void accountWithoutAnOwnerHasNoCustomer() {
		Account account = new Account(new newbank.server.Account("Savings", 25.0));
		assertNull(account.getCustomer());
		assertNull(account.getAccountId());
		assertEquals(bd("25.00"), account.getBalance());
	}

	@Test
	void accountAndOwnerThatPointAtEachOtherAreConvertedOnce() {
		// the bank account records its owner, and the owner lists the account: this
		// used to recurse until the stack overflowed
		newbank.server.Customer bob = new newbank.server.Customer(7, "Bob", "pw", "bob");
		newbank.server.Account savings = new newbank.server.Account("Savings", 10.0, bob);
		bob.addAccount(savings);

		Account account = new Account(savings);
		assertEquals(bd("10.00"), account.getBalance());
		assertEquals(7L, account.getCustomer().getCustomerId());
		assertEquals(1, account.getCustomer().getAccounts().size());
		assertSame(account.getCustomer(), account.getCustomer().getAccounts().get(0).getCustomer());
	}

	@Test
	void convertedCustomerCanTakeAndRepayALoan() {
		Customer carol = new Customer(bankCustomer());
		LoanService service = new LoanService(new ArrayList<>(List.of(carol)));
		LoanRequest loan = service.newLoanRequest(carol, bd("100"), bd("0.05"));
		service.studyCredit(loan.getLoanRequestId());
		Account savings = carol.getAccounts().get(0);
		service.makePayment(loan.getLoanRequestId(), bd("40"), savings);
		assertEquals(bd("60.50"), savings.getBalance());
		assertEquals(bd("60.00"), service.getCurrentLoanDebt(loan.getLoanRequestId()));
	}
}
