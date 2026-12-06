package newbank.server;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.net.Socket;

public class NewBankClientHandler extends Thread {

	private static final String BACK_TOKEN = "__BACK__";
	private static final String EXIT_TOKEN = "__EXIT__";

	private final NewBank bank;
	private final BufferedReader in;
	private final PrintWriter out;
	private final Socket socket;

	public NewBankClientHandler(Socket s) throws IOException {
		this(NewBank.getBank(), new BufferedReader(new InputStreamReader(s.getInputStream())),
				new PrintWriter(s.getOutputStream(), true), s);
	}

	// package-private so tests can run a whole session with their own bank (on a
	// temporary file) and in-memory input and output, without a socket
	NewBankClientHandler(NewBank bank, BufferedReader in, PrintWriter out) {
		this(bank, in, out, null);
	}

	private NewBankClientHandler(NewBank bank, BufferedReader in, PrintWriter out, Socket socket) {
		this.bank = bank;
		this.in = in;
		this.out = out;
		this.socket = socket;
	}

	private enum Outcome {
		CONTINUE, BACK, EXIT
	}

	@Override
	public void run() {
		try {
			while (true) {
				printWelcomeMenu();
				Integer choice = readMenuChoice(1, 3, -1, 3);
				if (choice == null || choice == 3) {
					if (choice != null) {
						out.println("Goodbye!");
					}
					return;
				}
				if (choice == 2) {
					Outcome regOutcome = register();
					if (regOutcome == Outcome.EXIT) {
						return;
					}
					continue;
				}
				CustomerID customer = logIn();
				if (customer == null) {
					return;
				}
				if (BACK_TOKEN.equals(customer.getKey())) {
					continue;
				}
				Outcome sessionOutcome = bank.isStaff(customer)
						? runStaffSession(customer)
						: runCustomerSession(customer);
				if (sessionOutcome == Outcome.EXIT) {
					return;
				}
			}
		} catch (IOException e) {
			System.out.println("Client connection closed: " + e.getMessage());
		} finally {
			closeQuietly();
		}
	}

	private void printWelcomeMenu() {
		out.println("=== Welcome to NewBank ===");
		out.println("1. Log in");
		out.println("2. Register");
		out.println("3. Exit");
		out.println("Enter choice:");
	}

	private Outcome register() throws IOException {
		String fullName = readNonEmptyText("Enter Full Name (or type BACK to go back, EXIT to exit):",
				"Full name cannot be empty. Please try again.");
		if (fullName == null || EXIT_TOKEN.equals(fullName)) {
			if (EXIT_TOKEN.equals(fullName)) {
				out.println("Goodbye!");
			}
			return Outcome.EXIT;
		}
		if (BACK_TOKEN.equals(fullName)) {
			return Outcome.BACK;
		}

		String userName;
		while (true) {
			userName = readNonEmptyText("Enter Username (no spaces, or type BACK to go back, EXIT to exit):",
					"Username cannot be empty. Please try again.");
			if (userName == null || EXIT_TOKEN.equals(userName)) {
				if (EXIT_TOKEN.equals(userName)) {
					out.println("Goodbye!");
				}
				return Outcome.EXIT;
			}
			if (BACK_TOKEN.equals(userName)) {
				return Outcome.BACK;
			}
			if (userName.contains(" ")) {
				out.println("Invalid username: username cannot contain spaces. Please try again.");
				continue;
			}
			break;
		}

		String password = readNonEmptyText("Enter Password (or type BACK to go back, EXIT to exit):",
				"Password cannot be empty. Please try again.", false);
		if (password == null || EXIT_TOKEN.equals(password)) {
			if (EXIT_TOKEN.equals(password)) {
				out.println("Goodbye!");
			}
			return Outcome.EXIT;
		}
		if (BACK_TOKEN.equals(password)) {
			return Outcome.BACK;
		}

		out.println(bank.registerCustomer(fullName, userName, password));
		return Outcome.CONTINUE;
	}

	// Returns authenticated CustomerID, CustomerID(BACK_TOKEN) on Back, or null on
	// disconnect/Exit.
	private CustomerID logIn() throws IOException {
		while (true) {
			out.println("Enter Username (or type BACK to go back, EXIT to exit):");
			String rawUser = in.readLine();
			if (rawUser == null) {
				return null;
			}
			String trimmedUser = rawUser.trim();
			if (trimmedUser.equalsIgnoreCase("EXIT")) {
				out.println("Goodbye!");
				return null;
			}
			if (trimmedUser.equalsIgnoreCase("BACK")) {
				return new CustomerID(BACK_TOKEN);
			}
			if (trimmedUser.isEmpty()) {
				out.println("Username cannot be empty. Please try again.");
				continue;
			}

			out.println("Enter Password (or type BACK to go back, EXIT to exit):");
			String password = in.readLine();
			if (password == null) {
				return null;
			}
			if (password.trim().equalsIgnoreCase("EXIT")) {
				out.println("Goodbye!");
				return null;
			}
			if (password.trim().equalsIgnoreCase("BACK")) {
				return new CustomerID(BACK_TOKEN);
			}

			out.println("Checking Details...");
			CustomerID customer = bank.checkLogInDetails(trimmedUser, password);
			if (customer != null) {
				out.println("Log In Successful.");
				return customer;
			}
			out.println("Log In Failed. Please try again.");
		}
	}

	private Outcome runCustomerSession(CustomerID customer) throws IOException {
		while (true) {
			printCustomerMenu();
			Integer choice = readMenuChoice(1, 11, 10, 11);
			if (choice == null || choice == 11) {
				if (choice != null) {
					out.println("Goodbye!");
				}
				return Outcome.EXIT;
			}
			if (choice == 10) {
				out.println("Log Out Successful. Goodbye " + customer.getKey() + ".");
				return Outcome.BACK;
			}
			System.out.println("Request from " + customer.getKey());
			Outcome step = handleCustomerChoice(customer, choice);
			if (step == Outcome.EXIT) {
				return Outcome.EXIT;
			}
		}
	}

	private void printCustomerMenu() {
		out.println("=== Customer Menu ===");
		out.println("1. View accounts summary");
		out.println("2. View account details");
		out.println("3. Open a new account");
		out.println("4. View account activity");
		out.println("5. Deposit money");
		out.println("6. Withdraw money");
		out.println("7. Transfer money");
		out.println("8. Apply for a loan");
		out.println("9. View my loans");
		out.println("10. Log out");
		out.println("11. Exit");
		out.println("Enter choice:");
	}

	private Outcome handleCustomerChoice(CustomerID customer, int choice) throws IOException {
		switch (choice) {
			case 1 :
				out.println(bank.processRequest(customer, "SHOWMYACCOUNTS"));
				return Outcome.CONTINUE;
			case 2 :
				out.println(bank.processRequest(customer, "SHOWACCOUNTDETAILS"));
				return Outcome.CONTINUE;
			case 3 : {
				String type = chooseAccountType("=== Open New Account: Choose Account Type ===", false);
				return dispatchIfSelected(type, () -> out.println(bank.processRequest(customer, "NEWACCOUNT " + type)));
			}
			case 4 : {
				String type = chooseAccountType("=== View Activity: Choose Account ===", true);
				return dispatchIfSelected(type,
						() -> out.println(bank.processRequest(customer, "SHOWACTIVITY " + type)));
			}
			case 5 : {
				String type = chooseAccountType("=== Deposit: Choose Account ===", true);
				if (type == null || EXIT_TOKEN.equals(type)) {
					return EXIT_TOKEN.equals(type) ? Outcome.EXIT : Outcome.EXIT;
				}
				if (BACK_TOKEN.equals(type)) {
					return Outcome.BACK;
				}
				String amount = readAmount("Enter deposit amount (or type BACK to go back, EXIT to exit):", null, null);
				return dispatchIfSelected(amount,
						() -> out.println(bank.processRequest(customer, "DEPOSIT " + type + " " + amount)));
			}
			case 6 : {
				String type = chooseAccountType("=== Withdraw: Choose Account ===", false);
				if (type == null || EXIT_TOKEN.equals(type)) {
					return Outcome.EXIT;
				}
				if (BACK_TOKEN.equals(type)) {
					return Outcome.BACK;
				}
				String amount = readAmount("Enter withdrawal amount (or type BACK to go back, EXIT to exit):", null,
						null);
				return dispatchIfSelected(amount,
						() -> out.println(bank.processRequest(customer, "WITHDRAW " + type + " " + amount)));
			}
			case 7 : {
				String fromType = chooseAccountType("=== Transfer: Choose Source Account ===", false);
				if (fromType == null || EXIT_TOKEN.equals(fromType)) {
					return Outcome.EXIT;
				}
				if (BACK_TOKEN.equals(fromType)) {
					return Outcome.BACK;
				}
				String targetAccount = readDigits(
						"Enter receiving account number (digits only, or type BACK to go back, EXIT to exit):",
						"Invalid account number: please enter digits only (e.g. 00000201).");
				if (targetAccount == null || EXIT_TOKEN.equals(targetAccount)) {
					return Outcome.EXIT;
				}
				if (BACK_TOKEN.equals(targetAccount)) {
					return Outcome.BACK;
				}
				String amount = readAmount("Enter transfer amount (or type BACK to go back, EXIT to exit):", null,
						null);
				return dispatchIfSelected(amount, () -> out.println(
						bank.processRequest(customer, "TRANSFER " + fromType + " " + targetAccount + " " + amount)));
			}
			case 8 : {
				String payoutType = chooseAccountType("=== Apply for Loan: Choose Payout Account ===", false);
				if (payoutType == null || EXIT_TOKEN.equals(payoutType)) {
					return Outcome.EXIT;
				}
				if (BACK_TOKEN.equals(payoutType)) {
					return Outcome.BACK;
				}
				String amount = readAmount(
						"Enter loan amount from 100.00 to 1000.00 (or type BACK to go back, EXIT to exit):",
						NewBank.MIN_LOAN, NewBank.MAX_LOAN);
				if (amount == null || EXIT_TOKEN.equals(amount)) {
					return Outcome.EXIT;
				}
				if (BACK_TOKEN.equals(amount)) {
					return Outcome.BACK;
				}
				String months = readIntInRange(
						"Enter loan term in months from 3 to 24 (or type BACK to go back, EXIT to exit):",
						NewBank.MIN_LOAN_MONTHS, NewBank.MAX_LOAN_MONTHS);
				return dispatchIfSelected(months, () -> out.println(
						bank.processRequest(customer, "APPLYLOAN " + amount + " " + months + " " + payoutType)));
			}
			case 9 :
				out.println(bank.processRequest(customer, "MYLOANS"));
				return Outcome.CONTINUE;
			default :
				return Outcome.CONTINUE;
		}
	}

	private Outcome runStaffSession(CustomerID staff) throws IOException {
		while (true) {
			printStaffMenu();
			Integer choice = readMenuChoice(1, 10, 9, 10);
			if (choice == null || choice == 10) {
				if (choice != null) {
					out.println("Goodbye!");
				}
				return Outcome.EXIT;
			}
			if (choice == 9) {
				out.println("Log Out Successful. Goodbye " + staff.getKey() + ".");
				return Outcome.BACK;
			}
			System.out.println("Request from " + staff.getKey());
			Outcome step = handleStaffChoice(staff, choice);
			if (step == Outcome.EXIT) {
				return Outcome.EXIT;
			}
		}
	}

	private void printStaffMenu() {
		out.println("=== Staff Menu ===");
		out.println("1. View pending accounts");
		out.println("2. Approve an account");
		out.println("3. Reject an account");
		out.println("4. View pending loans");
		out.println("5. Approve a loan");
		out.println("6. Reject a loan");
		out.println("7. Change account status");
		out.println("8. Look up a customer");
		out.println("9. Log out");
		out.println("10. Exit");
		out.println("Enter choice:");
	}

	private Outcome handleStaffChoice(CustomerID staff, int choice) throws IOException {
		switch (choice) {
			case 1 :
				out.println(bank.processRequest(staff, "PENDING"));
				return Outcome.CONTINUE;
			case 2 : {
				String accNum = readDigits(
						"Enter account number to approve (digits only, or type BACK to go back, EXIT to exit):",
						"Invalid account number: please enter digits only (e.g. 00000101).");
				return dispatchIfSelected(accNum, () -> out.println(bank.processRequest(staff, "APPROVE " + accNum)));
			}
			case 3 : {
				String accNum = readDigits(
						"Enter account number to reject (digits only, or type BACK to go back, EXIT to exit):",
						"Invalid account number: please enter digits only (e.g. 00000101).");
				return dispatchIfSelected(accNum, () -> out.println(bank.processRequest(staff, "REJECT " + accNum)));
			}
			case 4 :
				out.println(bank.processRequest(staff, "PENDINGLOANS"));
				return Outcome.CONTINUE;
			case 5 : {
				String loanId = readPositiveLong("Enter loan ID to approve (or type BACK to go back, EXIT to exit):");
				return dispatchIfSelected(loanId,
						() -> out.println(bank.processRequest(staff, "APPROVELOAN " + loanId)));
			}
			case 6 : {
				String loanId = readPositiveLong("Enter loan ID to reject (or type BACK to go back, EXIT to exit):");
				return dispatchIfSelected(loanId,
						() -> out.println(bank.processRequest(staff, "REJECTLOAN " + loanId)));
			}
			case 7 : {
				String accNum = readDigits("Enter account number (digits only, or type BACK to go back, EXIT to exit):",
						"Invalid account number: please enter digits only (e.g. 00000101).");
				if (accNum == null || EXIT_TOKEN.equals(accNum)) {
					return Outcome.EXIT;
				}
				if (BACK_TOKEN.equals(accNum)) {
					return Outcome.BACK;
				}
				String status = chooseAccountStatus();
				return dispatchIfSelected(status,
						() -> out.println(bank.processRequest(staff, "SETSTATUS " + accNum + " " + status)));
			}
			case 8 : {
				String query = readNonEmptyText(
						"Enter customer name, username, or account number (or type BACK to go back, EXIT to exit):",
						"Search query cannot be empty. Please try again.");
				if (EXIT_TOKEN.equals(query)) {
					out.println("Goodbye!");
				}
				return dispatchIfSelected(query, () -> out.println(bank.processRequest(staff, "LOOKUP " + query)));
			}
			default :
				return Outcome.CONTINUE;
		}
	}

	private Outcome dispatchIfSelected(String token, Runnable action) {
		if (token == null || EXIT_TOKEN.equals(token)) {
			return Outcome.EXIT;
		}
		if (BACK_TOKEN.equals(token)) {
			return Outcome.BACK;
		}
		action.run();
		return Outcome.CONTINUE;
	}

	private String chooseAccountType(String title, boolean includeLoan) throws IOException {
		int backOption = includeLoan ? 5 : 4;
		int exitOption = includeLoan ? 6 : 5;
		out.println(title);
		out.println("1. Savings");
		out.println("2. Cheque");
		out.println("3. Investment");
		if (includeLoan) {
			out.println("4. Loan");
		}
		out.println(backOption + ". Back");
		out.println(exitOption + ". Exit");
		out.println("Enter choice:");

		Integer choice = readMenuChoice(1, exitOption, backOption, exitOption);
		if (choice == null) {
			return null;
		}
		if (choice == backOption) {
			return BACK_TOKEN;
		}
		if (choice == exitOption) {
			out.println("Goodbye!");
			return EXIT_TOKEN;
		}
		switch (choice) {
			case 1 :
				return "Savings";
			case 2 :
				return "Cheque";
			case 3 :
				return "Investment";
			case 4 :
				return "Loan";
			default :
				return BACK_TOKEN;
		}
	}

	private String chooseAccountStatus() throws IOException {
		out.println("=== Choose Account Status ===");
		out.println("1. Active");
		out.println("2. Inactive");
		out.println("3. Closed");
		out.println("4. InReview");
		out.println("5. Back");
		out.println("6. Exit");
		out.println("Enter choice:");

		Integer choice = readMenuChoice(1, 6, 5, 6);
		if (choice == null) {
			return null;
		}
		switch (choice) {
			case 5 :
				return BACK_TOKEN;
			case 6 :
				out.println("Goodbye!");
				return EXIT_TOKEN;
			case 1 :
				return "Active";
			case 2 :
				return "Inactive";
			case 3 :
				return "Closed";
			case 4 :
				return "InReview";
			default :
				return BACK_TOKEN;
		}
	}

	// Reads a valid integer menu option in [min..max], re-asking on letters,
	// negative numbers, blanks, or out-of-range numbers. Returns null on EOF.
	private Integer readMenuChoice(int min, int max, int backOption, int exitOption) throws IOException {
		while (true) {
			String line = in.readLine();
			if (line == null) {
				return null;
			}
			String trimmed = line.trim();
			if (trimmed.equalsIgnoreCase("EXIT") && exitOption > 0) {
				return exitOption;
			}
			if (trimmed.equalsIgnoreCase("BACK") && backOption > 0) {
				return backOption;
			}
			if (trimmed.equalsIgnoreCase("LOGOUT") && backOption >= 9) {
				return backOption;
			}
			if (trimmed.startsWith("-") && trimmed.substring(1).matches("[0-9]+")) {
				out.println("Invalid choice: menu option cannot be negative. Please enter a number from " + min + " to "
						+ max + ":");
				continue;
			}
			if (!trimmed.matches("[0-9]{1,4}")) {
				out.println("Invalid choice: please enter a number from " + min + " to " + max + ":");
				continue;
			}
			int value = Integer.parseInt(trimmed);
			if (value < min || value > max) {
				out.println("Invalid choice: " + value + " is not on this menu. Please enter a number from " + min
						+ " to " + max + ":");
				continue;
			}
			return value;
		}
	}

	private String readAmount(String prompt, BigDecimal min, BigDecimal max) throws IOException {
		BigDecimal lower = min != null ? min : new BigDecimal("0.01");
		BigDecimal upper = max != null ? max : new BigDecimal("999999999999.99");
		while (true) {
			out.println(prompt);
			String line = in.readLine();
			if (line == null) {
				return null;
			}
			String trimmed = line.trim();
			if (trimmed.equalsIgnoreCase("BACK")) {
				return BACK_TOKEN;
			}
			if (trimmed.equalsIgnoreCase("EXIT")) {
				out.println("Goodbye!");
				return EXIT_TOKEN;
			}
			if (trimmed.startsWith("-")) {
				out.println("Invalid amount: amount cannot be negative. Please enter a positive amount.");
				continue;
			}
			if (!trimmed.matches("[0-9]{1,12}([.][0-9]{1,2})?")) {
				out.println("Invalid amount: please enter a positive number with at most 2 decimal places.");
				continue;
			}
			BigDecimal parsed = new BigDecimal(trimmed);
			if (parsed.compareTo(lower) < 0 || parsed.compareTo(upper) > 0) {
				out.println("Invalid amount: amount must be between " + lower.toPlainString() + " and "
						+ upper.toPlainString() + ".");
				continue;
			}
			return trimmed;
		}
	}

	private String readIntInRange(String prompt, int min, int max) throws IOException {
		while (true) {
			out.println(prompt);
			String line = in.readLine();
			if (line == null) {
				return null;
			}
			String trimmed = line.trim();
			if (trimmed.equalsIgnoreCase("BACK")) {
				return BACK_TOKEN;
			}
			if (trimmed.equalsIgnoreCase("EXIT")) {
				out.println("Goodbye!");
				return EXIT_TOKEN;
			}
			if (trimmed.startsWith("-") && trimmed.substring(1).matches("[0-9]+")) {
				out.println("Invalid number: value cannot be negative. Please enter a whole number from " + min + " to "
						+ max + ".");
				continue;
			}
			if (!trimmed.matches("[0-9]{1,4}")) {
				out.println("Invalid number: please enter a whole number from " + min + " to " + max + ".");
				continue;
			}
			int value = Integer.parseInt(trimmed);
			if (value < min || value > max) {
				out.println("Invalid number: value must be between " + min + " and " + max + ".");
				continue;
			}
			return String.valueOf(value);
		}
	}

	private String readDigits(String prompt, String errorMessage) throws IOException {
		while (true) {
			out.println(prompt);
			String line = in.readLine();
			if (line == null) {
				return null;
			}
			String trimmed = line.trim();
			if (trimmed.equalsIgnoreCase("BACK")) {
				return BACK_TOKEN;
			}
			if (trimmed.equalsIgnoreCase("EXIT")) {
				out.println("Goodbye!");
				return EXIT_TOKEN;
			}
			if (trimmed.startsWith("-")) {
				out.println("Invalid input: value cannot be negative. " + errorMessage);
				continue;
			}
			if (!trimmed.matches("[0-9]+")) {
				out.println(errorMessage);
				continue;
			}
			return trimmed;
		}
	}

	private String readPositiveLong(String prompt) throws IOException {
		while (true) {
			out.println(prompt);
			String line = in.readLine();
			if (line == null) {
				return null;
			}
			String trimmed = line.trim();
			if (trimmed.equalsIgnoreCase("BACK")) {
				return BACK_TOKEN;
			}
			if (trimmed.equalsIgnoreCase("EXIT")) {
				out.println("Goodbye!");
				return EXIT_TOKEN;
			}
			if (trimmed.startsWith("-")) {
				out.println("Invalid ID: ID cannot be negative. Please enter a positive whole number.");
				continue;
			}
			if (!trimmed.matches("[0-9]{1,18}") || Long.parseLong(trimmed) <= 0) {
				out.println("Invalid ID: please enter a positive whole number (e.g. 1).");
				continue;
			}
			return trimmed;
		}
	}

	private String readNonEmptyText(String prompt, String emptyError) throws IOException {
		return readNonEmptyText(prompt, emptyError, true);
	}

	private String readNonEmptyText(String prompt, String emptyError, boolean trimValue) throws IOException {
		while (true) {
			out.println(prompt);
			String line = in.readLine();
			if (line == null) {
				return null;
			}
			String trimmed = line.trim();
			if (trimmed.equalsIgnoreCase("BACK")) {
				return BACK_TOKEN;
			}
			if (trimmed.equalsIgnoreCase("EXIT")) {
				return EXIT_TOKEN;
			}
			if (line.isEmpty() || trimmed.isEmpty()) {
				out.println(emptyError);
				continue;
			}
			return trimValue ? trimmed : line;
		}
	}

	private void closeQuietly() {
		try {
			in.close();
		} catch (IOException e) {
			Thread.currentThread().interrupt();
		}
		out.close();
		if (socket != null) {
			try {
				socket.close();
			} catch (IOException ignored) {
			}
		}
	}
}
