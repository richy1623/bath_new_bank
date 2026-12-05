package newbank.server.loans.services;

import java.math.BigDecimal;

import newbank.server.loans.models.Customer;
import newbank.server.loans.models.LoanRequest;

public interface CustomerLoanOperations {
	Customer getCustomer(newbank.server.Customer customer);
	LoanRequest newLoanRequest(Customer customer, BigDecimal amount, BigDecimal interestRate);
	LoanRequest newLoanRequest(Customer customer, BigDecimal amount, BigDecimal interestRate, int termMonths,
			String accountNumber);
	Boolean studyCredit(Long loanRequestId);
	void rejectLoan(Long loanRequestId);
	BigDecimal amountOwed(LoanRequest loan);
}
