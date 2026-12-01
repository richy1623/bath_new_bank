package newbank.server;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;
import java.math.BigDecimal;
import java.math.RoundingMode;

@JsonPropertyOrder({"accountName", "balance", "accountNumber", "status", "transactions"})
public class Account {

	@Getter
	@JsonIgnore
	private Long accountId;
	@Getter
	private String accountName;
	@JsonProperty("balance")
	private BigDecimal balance;
	@Getter
	private String accountNumber;
	@Getter
	private Status status = Status.ACTIVE;
	@Getter
	@JsonIgnore
	private Customer customer;
	private ArrayList<Transaction> transactions = new ArrayList<>();

	// the constant names are what is saved in the customers file; the labels are
	// what customers see
	public enum Status {
		IN_REVIEW("InReview"), ACTIVE("Active"), INACTIVE("Inactive"), CLOSED("Closed");

		private final String label;

		Status(String label) {
			this.label = label;
		}

		public String toString() {
			return label;
		}
	}

	Account() {
	}

	public Account(String accountName, double openingBalance) {
		this(accountName, BigDecimal.valueOf(openingBalance).setScale(2, RoundingMode.HALF_UP));
	}

	Account(String accountName, BigDecimal openingBalance) {
		this.accountName = accountName;
		if (openingBalance.signum() < 0) {
			throw new IllegalArgumentException("Balance cannot be negative");
		}
		this.balance = openingBalance.setScale(2, RoundingMode.UNNECESSARY);
	}

	// plain decimal text with at least one decimal place, e.g. 0.0, 100.1, 12.34
	static String format(BigDecimal amount) {
		BigDecimal shown = amount.stripTrailingZeros();
		if (shown.scale() < 1) {
			shown = shown.setScale(1);
		}
		return shown.toPlainString();
	}

	void setAccountNumber(String accountNumber) {
		if (!accountNumber.matches("[0-9]+")) {
			throw new IllegalArgumentException("Account number must contain digits");
		}
		this.accountNumber = accountNumber;
	}

	// an account can only be closed once it is empty, and can't be reopened
	// afterwards
	public void setStatus(Status status) {
		java.util.Objects.requireNonNull(status);
		if (this.status == Status.CLOSED && status != Status.CLOSED) {
			throw new IllegalArgumentException("A closed account cannot be reopened");
		}
		if (status == Status.CLOSED && balance.signum() != 0) {
			throw new IllegalArgumentException("An account can only be closed when its balance is 0");
		}
		this.status = status;
	}

	// the account type made when staff approve a loan; its balance is what the
	// customer owes. NEWACCOUNT can't open one.
	static final String LOAN_TYPE = "Loan";

	// money can only go into a Loan account, as a repayment (TRANSFER to its
	// number, or DEPOSIT Loan); it can't send money, be withdrawn from or receive
	// a loan payout, so the money owed can't be spent
	@JsonIgnore
	public boolean isLoan() {
		return LOAN_TYPE.equals(accountName);
	}

	// only Active accounts can deposit, withdraw or send a transfer
	@JsonIgnore
	public boolean isActive() {
		return status == Status.ACTIVE;
	}

	// Inactive accounts can still be paid by other customers, but can't send money
	public boolean canReceiveTransfer() {
		return status == Status.ACTIVE || status == Status.INACTIVE;
	}

	// puts back the status an account had before a change that couldn't be saved;
	// skips the rules in setStatus, because it only ever restores an earlier state
	void restoreStatus(Status status) {
		this.status = status;
	}

	public BigDecimal balanceAmount() {
		return balance.setScale(2, RoundingMode.UNNECESSARY);
	}

	void restore(BigDecimal balance, int transactionCount) {
		setBalance(balance);
		transactions.subList(transactionCount, transactions.size()).clear();
	}

	void recordTransfer(BigDecimal amount, java.time.LocalDate date, String counterparty) {
		balance = balance.add(amount);
		transactions.add(new Transaction(amount, date, counterparty));
	}

	void recordDeposit(BigDecimal amount, java.time.LocalDate date) {
		balance = balance.add(amount);
		transactions.add(new Transaction(amount, date, "Deposit"));
	}

	void recordWithdrawal(BigDecimal amount, java.time.LocalDate date) {
		balance = balance.subtract(amount);
		transactions.add(new Transaction(amount.negate(), date, "Withdrawal"));
	}

	public Account(String accountName, double openingBalance, Customer customer) {
		this(accountName, openingBalance);
		this.customer = customer;
	}

	@JsonIgnore
	public double getBalance() {
		return balance.doubleValue();
	}

	public List<Transaction> getTransactions() {
		return java.util.Collections.unmodifiableList(transactions);
	}

	public void addTransaction(Transaction transaction) {
		transactions.add(transaction);
	}

	public String toString() {
		return (accountName + ": " + format(balance));
	}

	public void setBalance(BigDecimal balance) {
		this.balance = balance.setScale(2, RoundingMode.HALF_UP);
	}

}
