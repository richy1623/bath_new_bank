package newbank.server.loans.services;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import newbank.server.loans.models.Account;
import newbank.server.loans.models.Customer;
import newbank.server.loans.models.LoanPayment;
import newbank.server.loans.models.LoanRequest;
import newbank.server.loans.models.Money;

class LoanServiceQueriesTest {

	private LoanService service;
	private Customer dana;
	private LoanRequest pending;
	private LoanRequest approved;

	private static BigDecimal bd(String value) {
		return new BigDecimal(value);
	}

	// Dana has a pending loan (1) and an approved, active loan (2) owing 300
	@BeforeEach
	void setUp() {
		dana = new Customer(7L, "Dana Lee", "NI-DL-007", new ArrayList<>(), new ArrayList<>());
		service = new LoanService(new ArrayList<>(List.of(dana)));
		pending = service.newLoanRequest(dana, bd("200"), bd("0.05"));
		approved = service.newLoanRequest(dana, bd("300"), bd("0.05"));
		service.studyCredit(approved.getLoanRequestId());
	}

	@Test
	void currentDebtIsReturnedForAKnownLoan() {
		assertEquals(bd("300.00"), service.getCurrentLoanDebt(approved.getLoanRequestId()));
	}

	@Test
	void currentDebtOfAnUnknownLoanIsAnError() {
		assertThrows(IllegalArgumentException.class, () -> service.getCurrentLoanDebt(99L));
	}

	@Test
	void paymentHistoryOfAnUnknownLoanIsAnError() {
		assertThrows(IllegalArgumentException.class, () -> service.getPaymentsHistory(99L));
	}

	@Test
	void activeLoansNeedACustomer() {
		assertThrows(IllegalArgumentException.class, () -> service.getActiveLoans(null));
	}

	@Test
	void activeLoansLeaveOutPendingOnes() {
		assertEquals(List.of(approved), service.getActiveLoans(dana));
	}

	@Test
	void aPendingLoanCannotBePaid() {
		Account account = new Account(70L, dana, bd("1000"));
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> service.makePayment(pending.getLoanRequestId(), bd("50"), account));
		assertEquals("Loan is not active", error.getMessage());
		assertEquals(bd("1000.00"), account.getBalance());
		assertTrue(pending.getLoanPayments().isEmpty());
	}

	@Test
	void moneyOfNullStaysNull() {
		assertNull(Money.of(null));
	}

	@Test
	void paymentWithoutAnIdKeepsItsDetails() {
		Account account = new Account(70L, dana, bd("1000"));
		LocalDateTime when = LocalDateTime.of(2026, 12, 3, 9, 30);
		LoanPayment payment = new LoanPayment(bd("25.5"), when, account, approved);
		assertNull(payment.getPaymentId());
		assertEquals(bd("25.50"), payment.getAmount());
		assertEquals(when, payment.getDate());
		assertSame(account, payment.getSourceAccount());
		assertSame(approved, payment.getLoanRequest());
	}

	@Test
	void customerKeepsItsDetails() {
		assertEquals(7L, dana.getCustomerId());
		assertEquals("Dana Lee", dana.getName());
		assertEquals("NI-DL-007", dana.getNationalId());
	}
}
