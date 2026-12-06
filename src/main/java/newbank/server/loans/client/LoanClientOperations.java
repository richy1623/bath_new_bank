package newbank.server.loans.client;
import newbank.server.loans.services.LoanService;
import newbank.server.loans.models.Customer;
import newbank.server.loans.models.LoanRequest;

import java.math.BigDecimal;
import java.util.List;

public class LoanClientOperations {

	private static final String INVALID_ARGS = "Invalid command. Please provide the correct number of arguments.";

	private LoanService loanService;

	public LoanClientOperations() {
		this.loanService = new LoanService();
	}

	public LoanClientOperations(List<Customer> customers) {
		this.loanService = new LoanService(customers);
	}

	public LoanClientOperations(LoanService loanService) {
		this.loanService = loanService;
	}

	/**
	 * Processes the terminal input for loan operations of a given customer
	 * 
	 * @param customerID
	 * @param command
	 * 
	 *            Use cases: - Know whether a loan is still active LOANOPERATIONS
	 *            isActive <loanRequesId> - Request a new loan LOANOPERATIONS
	 *            request <amount> <interestRate> - Make study credit LOANOPERATIONS
	 *            studyCredit <loanRequesId>
	 */
	public String process(newbank.server.Customer customer, String[] command) {
		// Select the operation
		if (command.length < 3) {
			return INVALID_ARGS;
		}
		String operation = command[1];
		switch (operation) {
			case "isActive" :
				return isActive(command[2]);
			case "request" :
				if (command.length < 4) {
					return INVALID_ARGS;
				}
				return request(customer, command[2], command[3]);
			case "studyCredit" :
				return studyCredit(command[2]);
			default :
				return "Unknown command: " + operation;
		}
	}

	private String isActive(String loanRequestId) {
		Boolean isActive = null;
		try {
			isActive = loanService.activeLoan(Long.parseLong(loanRequestId));
		} catch (Exception e) {
			return "Error checking loan status: " + e.getMessage();
		}
		return "Loan is " + (isActive ? "active" : "inactive");
	}

	private String request(newbank.server.Customer customer, String amount, String interestRate) {
		try {
			// 1. Get Customer object
			Customer loanCustomer = loanService.getCustomer(customer);
			// 2. Create a new loan request
			LoanRequest loanRequest = loanService.newLoanRequest(loanCustomer, new BigDecimal(amount),
					new BigDecimal(interestRate));
			return "Operation processed successfully. Here are the details: " + loanRequest.toString();
		} catch (NumberFormatException e) {
			return "Error requesting loan: amount and interest rate must be numbers";
		} catch (IllegalArgumentException e) {
			return "Error requesting loan: " + e.getMessage();
		}
	}

	private String studyCredit(String loanRequestId) {
		Boolean success = null;
		try {
			success = loanService.studyCredit(Long.parseLong(loanRequestId));
		} catch (Exception e) {
			return "Error processing study credit: " + e.getMessage();
		}
		if (!success) {
			return "Failed to process study credit for loan request ID: " + loanRequestId;
		}
		return "Study credit processed successfully for loan request ID: " + loanRequestId;
	}
}
