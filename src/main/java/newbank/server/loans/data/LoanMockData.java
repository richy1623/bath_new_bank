package newbank.server.loans.data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import newbank.server.loans.models.Customer;
import newbank.server.loans.models.LoanPayment;
import newbank.server.loans.models.LoanRequest;
import newbank.server.loans.models.Account;

public class LoanMockData {

	public static List<Customer> getCustomers() {

		// Customers
		Customer john = new Customer(3l, "John");
		Customer crhistina = new Customer(2l, "Christina");
		Customer baghy = new Customer(1l, "Baghy");

		// Accounts
		john.getAccounts().add(new Account(1l, john, BigDecimal.valueOf(250.0)));
		crhistina.getAccounts().add(new Account(2l, crhistina, BigDecimal.valueOf(1500.0)));
		baghy.getAccounts().add(new Account(3l, baghy, BigDecimal.valueOf(1000.0)));

		// New Loan Requests
		john.getLoanRequests().add(new LoanRequest(10l, john, BigDecimal.valueOf(5000.0), BigDecimal.valueOf(5.0)));

		crhistina.getLoanRequests()
				.add(new LoanRequest(11l, crhistina, BigDecimal.valueOf(3000.0), BigDecimal.valueOf(4.5)));

		// ---Existing loan requests---
		LoanRequest baghyFirstLoan = new LoanRequest(99l, baghy, BigDecimal.valueOf(20000.0),
				BigDecimal.valueOf(8000.0), BigDecimal.valueOf(5.0), true, true, false, new ArrayList<>());

		LoanRequest baghySecondLoan = new LoanRequest(100l, baghy, BigDecimal.valueOf(15000.0),
				BigDecimal.valueOf(5000.0), BigDecimal.valueOf(4.5), true, true, false, new ArrayList<>());

		baghyFirstLoan.getLoanPayments().add(new LoanPayment(320l, BigDecimal.valueOf(7000.0), LocalDateTime.now(),
				baghy.getAccounts().get(0), baghyFirstLoan));
		baghyFirstLoan.getLoanPayments().add(new LoanPayment(321l, BigDecimal.valueOf(5000.0), LocalDateTime.now(),
				baghy.getAccounts().get(0), baghyFirstLoan));

		baghySecondLoan.getLoanPayments().add(new LoanPayment(322l, BigDecimal.valueOf(10000.0), LocalDateTime.now(),
				baghy.getAccounts().get(0), baghySecondLoan));

		baghy.getLoanRequests().add(baghyFirstLoan);
		baghy.getLoanRequests().add(baghySecondLoan);

		LoanRequest johnFirstLoan = new LoanRequest(101l, john, BigDecimal.valueOf(10000.0), BigDecimal.valueOf(7000.0),
				BigDecimal.valueOf(5.0), true, true, false, new ArrayList<>());

		johnFirstLoan.getLoanPayments().add(new LoanPayment(323l, BigDecimal.valueOf(3000.0), LocalDateTime.now(),
				john.getAccounts().get(0), johnFirstLoan));

		john.getLoanRequests().add(johnFirstLoan);

		// Take existing customers and return as a list
		return List.of(john, crhistina, baghy);
	}

}
