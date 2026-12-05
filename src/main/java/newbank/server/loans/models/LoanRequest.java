package newbank.server.loans.models;

import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;

public class LoanRequest {
	private Long loanRequestId;
	private Customer customer;
	private BigDecimal requestedAmount;
	private BigDecimal currentDebt;
	private BigDecimal interestRate;
	private Boolean active;
	private Boolean approved;
	private Boolean pending;
	private List<LoanPayment> loanPayments;
	// set when a customer applies through the server (APPLYLOAN); null for loans
	// created without them
	private Integer termMonths;
	private String accountNumber;
	private String loanAccountNumber;

	// New Loan Request
	public LoanRequest(Long loanRequestId, Customer customer, BigDecimal requestedAmount, BigDecimal interestRate) {
		this.loanRequestId = loanRequestId;
		this.customer = customer;
		this.requestedAmount = Money.of(requestedAmount);
		this.currentDebt = this.requestedAmount;
		this.interestRate = interestRate;
		this.active = false;
		this.approved = false;
		this.pending = true;
		this.loanPayments = new ArrayList<>();
	}

	// Existing Loan Request
	public LoanRequest(Long loanRequestId, Customer customer, BigDecimal requestedAmount, BigDecimal currentDebt,
			BigDecimal interestRate, Boolean active, Boolean approved, Boolean pending,
			List<LoanPayment> loanPayments) {
		this.loanRequestId = loanRequestId;
		this.customer = customer;
		this.requestedAmount = Money.of(requestedAmount);
		this.currentDebt = Money.of(currentDebt);
		this.interestRate = interestRate;
		this.active = active;
		this.approved = approved;
		this.pending = pending;
		this.loanPayments = loanPayments;
	}

	public Long getLoanRequestId() {
		return loanRequestId;
	}

	public Customer getCustomer() {
		return customer;
	}

	public BigDecimal getRequestedAmount() {
		return requestedAmount;
	}

	public BigDecimal getCurrentDebt() {
		return currentDebt;
	}

	public BigDecimal getInterestRate() {
		return interestRate;
	}

	public Boolean isActive() {
		return active;
	}

	public Boolean isApproved() {
		return approved;
	}

	public Boolean isPending() {
		return pending;
	}

	public List<LoanPayment> getLoanPayments() {
		return loanPayments;
	}

	// the loan's length in months
	public Integer getTermMonths() {
		return termMonths;
	}

	// the number of the account the money should be paid into
	public String getAccountNumber() {
		return accountNumber;
	}

	public void setApplicationDetails(int termMonths, String accountNumber) {
		this.termMonths = termMonths;
		this.accountNumber = accountNumber;
	}

	public String getLoanAccountNumber() {
		return loanAccountNumber;
	}

	// links an approved loan to its Loan account and sets what is owed (the
	// amount plus interest)
	public void startLoan(BigDecimal amountOwed, String loanAccountNumber) {
		this.currentDebt = Money.of(amountOwed);
		this.loanAccountNumber = loanAccountNumber;
	}

	public void approve() {
		this.approved = true;
		this.pending = false;
		this.active = true;
	}

	// a rejected loan is no longer pending, was never approved and is not active
	public void reject() {
		this.approved = false;
		this.pending = false;
		this.active = false;
	}

	// puts a decision back to Pending, owing nothing extra and with no Loan
	// account; only used when the decision couldn't be saved
	public void undoDecision() {
		this.approved = false;
		this.pending = true;
		this.active = false;
		this.currentDebt = requestedAmount;
		this.loanAccountNumber = null;
	}

	// takes back a payment made by LoanService.makePayment(): the debt goes back
	// up and the loan is active again. Only used when the payment couldn't be
	// saved.
	public void undoPayment(LoanPayment payment) {
		this.loanPayments.remove(payment);
		this.currentDebt = currentDebt.add(payment.getAmount());
		this.active = true;
	}

	public void reduceDebt(BigDecimal amount) {
		this.currentDebt = currentDebt.subtract(Money.of(amount));
	}

	@Override
	public String toString() {
		String status = Boolean.TRUE.equals(pending)
				? "Pending"
				: Boolean.TRUE.equals(active) ? "Active" : Boolean.TRUE.equals(approved) ? "Closed" : "Rejected";
		return "Loan " + loanRequestId + ": requested " + requestedAmount + ", current debt " + currentDebt
				+ ", interest rate " + interestRate + "%, status " + status;
	}

	public void close() {
		if (this.currentDebt.signum() == 0) {
			this.active = false;
		}
	}
}
