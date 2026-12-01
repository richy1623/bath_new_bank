package newbank.server;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.LocalDate;
import java.math.BigDecimal;

public class Transaction {

	@JsonProperty("amount")
	private BigDecimal amount;
	private LocalDate date;
	private String beneficiary;

	Transaction() {
	}

	public Transaction(double amount, LocalDate date, String beneficiary) {
		this(BigDecimal.valueOf(amount), date, beneficiary);
	}
	public Transaction(BigDecimal amount, LocalDate date, String beneficiary) {
		this.amount = amount;
		this.date = date;
		this.beneficiary = beneficiary;
	}

	@JsonIgnore
	public double getAmount() {
		return amount.doubleValue();
	}

	BigDecimal amountValue() {
		return amount;
	}

	public LocalDate getDate() {
		return date;
	}

	public String getBeneficiary() {
		return beneficiary;
	}

	public String toString() {
		return Account.format(amount) + " | " + date + " | " + beneficiary;
	}
}
