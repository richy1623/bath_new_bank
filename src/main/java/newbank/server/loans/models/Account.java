package newbank.server.loans.models;

import java.math.BigDecimal;

public class Account {
	private Long accountId;
	private Customer customer;
	private BigDecimal balance;

	public Account(Long accountId, Customer customer, BigDecimal balance) {
		this.accountId = accountId;
		this.customer = customer;
		this.balance = Money.of(balance);
	}

	// a copy of a bank account.
	public Account(newbank.server.Account account) {
		this(account, account.getCustomer() == null ? null : new Customer(account.getCustomer()));
	}

	// a copy of a bank account that belongs to an owner already converted.
	Account(newbank.server.Account account, Customer owner) {
		this.accountId = account.getAccountId();
		this.customer = owner;
		this.balance = Money.of(account.balanceAmount());
	}

	public Long getAccountId() {
		return accountId;
	}

	public Customer getCustomer() {
		return customer;
	}

	public BigDecimal getBalance() {
		return balance;
	}

	public void makePayment(BigDecimal amount) {
		this.balance = balance.subtract(Money.of(amount));
	}
}
