package newbank.server;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.math.BigDecimal;
import java.math.RoundingMode;

public class NewBank {

	// customers are saved to this plain text file (in the folder the server is
	// started from,
	// which is the project folder when you follow the README)
	private static final String CUSTOMERS_FILE = "customers_database.txt";

	private static class Holder {
		static final NewBank BANK = new NewBank(CUSTOMERS_FILE);
	}
	private HashMap<String, Customer> customers;
	private CustomerDatabase database;
	// false if the file exists but couldn't be loaded. Saving is then switched off,
	// so the empty customer list in memory never overwrites the real file.
	private boolean canSave = true;
	// the ID the next registered customer will get (one more than the highest ID so
	// far)
	private int nextId = 1;
	private final Clock clock;

	// account numbers are customer ID * 100 + position, so a 100th account would
	// get the next customer's first number (closed accounts keep their numbers)
	private static final int MAX_ACCOUNTS = 99;

	// created when the file has no staff user, so the bank always has one
	static final String DEFAULT_STAFF_USERNAME = "Staff";
	static final String DEFAULT_STAFF_PASSWORD = "staff123";

	// shown to staff when they log in and when they type MENU; one line, like every
	// other reply
	static final String STAFF_MENU = "Staff menu: PENDING, APPROVE <AccountNumber>, REJECT <AccountNumber>, "
			+ "SETSTATUS <AccountNumber> <Status>, MENU, LOGOUT";

	// only these account types may be created with NEWACCOUNT
	private static final String[] VALID_ACCOUNT_TYPES = {"Savings", "Cheque", "Investment"};

	// package-private (not private) so the tests can create a bank that uses a
	// temporary file
	NewBank(String customersFile) {
		this(customersFile, Clock.systemDefaultZone());
	}

	NewBank(String customersFile, Clock clock) {
		this.clock = clock;
		customers = new HashMap<>();
		database = new CustomerDatabase(customersFile);
		// on start: if the file exists, load it and move on;
		// if not (first run), create it from the test data
		if (database.exists()) {
			try {
				customers = database.load();
				// keep nextId above every ID already used, so IDs stay unique
				for (Customer c : customers.values()) {
					if (c.getId() >= nextId) {
						nextId = c.getId() + 1;
					}
				}
			} catch (IOException e) {
				canSave = false;
				System.out.println("ERROR: could not load customers: " + e.getMessage());
				System.out.println("Saving is switched off so " + customersFile + " is not overwritten. "
						+ "Fix or remove the file and restart the server.");
			}
		} else {
			addTestData();
			try {
				database.save(customers);
			} catch (IOException e) {
				System.out.println("ERROR: could not create " + customersFile + ": " + e.getMessage());
			}
		}
		addDefaultStaffIfMissing();
	}

	// adds the Staff / staff123 user if there is no staff user yet, including to
	// files saved before staff existed
	private void addDefaultStaffIfMissing() {
		if (!canSave) {
			return; // the file couldn't be loaded, so it mustn't be overwritten
		}
		for (Customer c : customers.values()) {
			if (c.isStaff()) {
				return;
			}
		}
		if (customers.containsKey(DEFAULT_STAFF_USERNAME)) {
			System.out.println(
					"WARNING: no staff user was added, because a customer is already called " + DEFAULT_STAFF_USERNAME);
			return;
		}
		Customer staff = new Customer(nextId++, "Staff", DEFAULT_STAFF_PASSWORD);
		staff.setRole(Customer.Role.STAFF);
		customers.put(DEFAULT_STAFF_USERNAME, staff);
		String saveError = saveCustomers();
		if (saveError != null) {
			System.out.println("WARNING: the staff user is only kept until the server stops");
		}
	}

	private void addTestData() {
		// test customers get IDs 1-3 and have no full name or password
		Customer bhagy = new Customer(nextId++, "", null);
		Account bhagySavings = new Account("Savings", 1000.0);
		bhagySavings.addTransaction(new Transaction(1000.0, LocalDate.now(clock), "Opening"));
		bhagy.addAccount(bhagySavings);
		customers.put("Bhagy", bhagy);

		Customer christina = new Customer(nextId++, "", null);
		Account christinaSavings = new Account("Savings", 1500.0);
		christinaSavings.addTransaction(new Transaction(1500.0, LocalDate.now(clock), "Opening"));
		christina.addAccount(christinaSavings);
		customers.put("Christina", christina);

		Customer john = new Customer(nextId++, "", null);
		Account johnCheque = new Account("Cheque", 250.0);
		johnCheque.addTransaction(new Transaction(250.0, LocalDate.now(clock), "Opening"));
		john.addAccount(johnCheque);
		customers.put("John", john);
	}

	public static NewBank getBank() {
		return Holder.BANK;
	}

	// returns a CustomerID only if the username exists AND the password matches,
	// otherwise null
	public synchronized CustomerID checkLogInDetails(String userName, String password) {
		Customer customer = customers.get(userName);
		if (customer != null && customer.checkPassword(password)) {
			return new CustomerID(userName);
		}
		return null;
	}

	// the reply to a successful login: staff get the staff menu, customers the
	// usual
	// prompt
	public synchronized String loginMessage(CustomerID customer) {
		Customer c = customers.get(customer.getKey());
		if (c != null && c.isStaff()) {
			return "Log In Successful. " + STAFF_MENU;
		}
		return "Log In Successful. What do you want to do?";
	}

	// REGISTER: adds a new customer (with no accounts and a unique ID) to the
	// customers HashMap
	// and saves it. The client handler asks for each detail on its own line, so
	// names and
	// passwords can contain spaces.
	// Returns "SUCCESS", or "FAIL: <reason>" so the customer knows what to fix.
	public synchronized String registerCustomer(String fullName, String userName, String password) {
		if (fullName == null || userName == null || password == null) {
			return "FAIL: Full name, username and password are all required";
		}
		fullName = fullName.trim();
		userName = userName.trim();
		if (fullName.isEmpty()) {
			return "FAIL: Full name cannot be empty";
		}
		if (userName.isEmpty() || userName.contains(" ")) {
			return "FAIL: Username cannot be empty or contain spaces";
		}
		if (password.isEmpty()) {
			return "FAIL: Password cannot be empty";
		}
		// reject every delimiter used by the plain-text customer and transaction format
		if (containsFileSeparator(fullName) || containsFileSeparator(userName) || containsFileSeparator(password)) {
			return "FAIL: Full name, username and password cannot contain file separators (, ; # | ~ :)";
		}
		if (customers.containsKey(userName)) {
			return "FAIL: Username " + userName + " is already taken";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so new customers cannot be saved right now";
		}
		Customer newCustomer = new Customer(nextId++, fullName, password);
		customers.put(userName, newCustomer);
		String saveError = saveCustomers();
		if (saveError != null) {
			// undo, so we never tell the customer they're registered when they'd be lost on
			// restart
			customers.remove(userName);
			return saveError;
		}
		return "SUCCESS";
	}

	// commands from the NewBank customer are processed in this method
	public synchronized String processRequest(CustomerID customer, String request) {
		if (customer == null || request == null || !customers.containsKey(customer.getKey())) {
			return "FAIL: No active customer session";
		}
		String trimmed = request.trim();
		if (trimmed.isEmpty()) {
			return "FAIL: Unknown command";
		}
		String[] parts = trimmed.split("\\s+");
		String command = parts[0];
		// staff only use the staff menu; customers can't reach any of it
		// (LOGOUT is handled by NewBankClientHandler for everyone)
		boolean isStaff = customers.get(customer.getKey()).isStaff();
		if ("SETSTATUS".equals(command)) {
			return isStaff ? setStatus(parts) : "FAIL: Only staff can change account statuses";
		}
		if ("MENU".equals(command)) {
			return isStaff ? STAFF_MENU : "FAIL: Only staff can use the staff menu";
		}
		if ("PENDING".equals(command) || "APPROVE".equals(command) || "REJECT".equals(command)) {
			if (!isStaff) {
				return "FAIL: Only staff can review new accounts";
			}
			return "PENDING".equals(command) ? pendingAccounts(parts) : reviewAccount(parts);
		}
		if (isStaff) {
			return "FAIL: Not a staff command. Type MENU to see the staff menu";
		}
		// Keep transfer-related commands outside the core command switch so independent
		// features can add switch cases without colliding in NewBank.java.
		if ("SHOWACCOUNTDETAILS".equals(command)) {
			return showAccountDetails(customer, parts);
		}
		if ("TRANSFER".equals(command)) {
			return transfer(customer, parts);
		}
		if ("DEPOSIT".equals(command)) {
			return deposit(customer, parts);
		}
		if ("WITHDRAW".equals(command)) {
			return withdraw(customer, parts);
		}
		switch (command) {
			case "SHOWMYACCOUNTS" :
				return showMyAccounts(customer);
			case "NEWACCOUNT" :
				return newAccount(customer, parts);
			case "SHOWACTIVITY" :
				return showActivity(customer, parts);
			case "LOANOPERATIONS" :
				return null;
			default :
				return "FAIL: Unknown command";
		}
	}

	// SETSTATUS <AccountNumber> <Status>, staff only
	private String setStatus(String[] parts) {
		if (parts.length != 3) {
			return "FAIL: Type SETSTATUS <AccountNumber> <Status>, for example SETSTATUS 00000102 Active";
		}
		Account.Status status = null;
		for (Account.Status s : Account.Status.values()) {
			if (s.toString().equalsIgnoreCase(parts[2])) {
				status = s;
			}
		}
		if (status == null) {
			return "FAIL: Status must be InReview, Active, Inactive or Closed";
		}
		Account account = null;
		for (Customer c : customers.values()) {
			for (Account a : c.getAccounts()) {
				if (parts[1].equals(a.getAccountNumber())) {
					account = a;
				}
			}
		}
		if (account == null) {
			return "FAIL: Account " + parts[1] + " not found";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		Account.Status before = account.getStatus();
		try {
			account.setStatus(status);
		} catch (IllegalArgumentException e) {
			// closing an account that still has money, or reopening a closed one
			return "FAIL: " + e.getMessage();
		}
		String saveError = saveCustomers();
		if (saveError != null) {
			account.restoreStatus(before);
			return saveError;
		}
		return "SUCCESS";
	}

	// PENDING, staff only: every InReview account on one line, sorted by account
	// number, as "<AccountNumber> | <Username> | <Type>"
	private String pendingAccounts(String[] parts) {
		if (parts.length != 1) {
			return "FAIL: Type PENDING";
		}
		TreeMap<String, String> pending = new TreeMap<>();
		for (Map.Entry<String, Customer> entry : customers.entrySet()) {
			for (Account a : entry.getValue().getAccounts()) {
				if (a.getStatus() == Account.Status.IN_REVIEW) {
					pending.put(a.getAccountNumber(),
							a.getAccountNumber() + " | " + entry.getKey() + " | " + a.getAccountName());
				}
			}
		}
		return pending.isEmpty() ? "No pending accounts" : String.join("; ", pending.values());
	}

	// APPROVE <AccountNumber> makes an InReview account Active.
	// REJECT <AccountNumber> deletes an InReview account completely; the customer
	// keeps their login and can open that type again. An InReview account can't
	// send or receive money, so no other account needs changing. Only empty
	// accounts can be rejected, because accounts saved before statuses existed
	// load as InReview and may still hold money.
	private String reviewAccount(String[] parts) {
		String command = parts[0];
		if (parts.length != 2) {
			return "FAIL: Type " + command + " <AccountNumber>, for example " + command + " 00000101";
		}
		Customer owner = null;
		Account account = null;
		for (Customer c : customers.values()) {
			for (Account a : c.getAccounts()) {
				if (parts[1].equals(a.getAccountNumber())) {
					owner = c;
					account = a;
				}
			}
		}
		if (account == null) {
			return "FAIL: Account " + parts[1] + " not found";
		}
		if (account.getStatus() != Account.Status.IN_REVIEW) {
			return "FAIL: Account " + parts[1] + " is " + account.getStatus()
					+ ". Only InReview accounts can be approved or rejected";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		if ("APPROVE".equals(command)) {
			account.setStatus(Account.Status.ACTIVE);
			String saveError = saveCustomers();
			if (saveError != null) {
				account.restoreStatus(Account.Status.IN_REVIEW);
				return saveError;
			}
		} else {
			if (account.balanceAmount().signum() != 0) {
				return "FAIL: Account " + parts[1] + " still has money in it, so it cannot be rejected";
			}
			int position = owner.getAccounts().indexOf(account);
			owner.getAccounts().remove(position);
			String saveError = saveCustomers();
			if (saveError != null) {
				owner.getAccounts().add(position, account);
				return saveError;
			}
		}
		return "SUCCESS";
	}

	private String showMyAccounts(CustomerID customer) {
		String accounts = customers.get(customer.getKey()).accountsToString();
		return accounts.isEmpty() ? "No accounts" : accounts;
	}

	// NEWACCOUNT <Type>: opening balance is always 0, and the account is InReview
	// until the bank makes it Active
	private String newAccount(CustomerID customerID, String[] parts) {
		if (parts.length != 2) {
			return "FAIL: Type NEWACCOUNT <Type>, for example NEWACCOUNT Savings";
		}
		String canonicalType = canonicalAccountType(parts[1]);
		if (canonicalType == null) {
			return "FAIL: Account type must be Savings, Cheque or Investment";
		}
		Customer customer = customers.get(customerID.getKey());
		if (customer.hasAccountType(canonicalType)) {
			return "FAIL: You already have a " + canonicalType + " account";
		}
		if (customer.getAccounts().size() >= MAX_ACCOUNTS) {
			return "FAIL: You cannot open any more accounts";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		Account account = new Account(canonicalType, 0.0);
		account.setStatus(Account.Status.IN_REVIEW);
		account.addTransaction(new Transaction(0.0, LocalDate.now(clock), "Opening"));
		customer.addAccount(account);
		String saveError = saveCustomers();
		if (saveError != null) {
			customer.getAccounts().remove(account);
			return saveError;
		}
		return "SUCCESS";
	}

	// SHOWACTIVITY <AccountType>
	private String showActivity(CustomerID customerID, String[] parts) {
		if (parts.length != 2) {
			return "FAIL: Type SHOWACTIVITY <AccountType>, for example SHOWACTIVITY Savings";
		}
		Customer customer = customers.get(customerID.getKey());
		Account account = customer.getAccount(parts[1]);
		if (account == null) {
			return "FAIL: Account " + parts[1] + " not found";
		}
		if (account.getTransactions().isEmpty()) {
			return "No transactions";
		}
		String result = "";
		for (Transaction t : account.getTransactions()) {
			if (!result.isEmpty()) {
				result += "; ";
			}
			result += t.toString();
		}
		return result;
	}

	private String canonicalAccountType(String type) {
		if (type == null) {
			return null;
		}
		for (String valid : VALID_ACCOUNT_TYPES) {
			if (valid.equalsIgnoreCase(type)) {
				return valid;
			}
		}
		return null;
	}

	// Keep SHOWMYACCOUNTS compatible; use this command to discover account numbers.
	private String showAccountDetails(CustomerID customerID, String[] parts) {
		if (parts.length != 1) {
			return "FAIL: Type SHOWACCOUNTDETAILS";
		}
		String result = "";
		for (Account account : customers.get(customerID.getKey()).getAccounts()) {
			if (!result.isEmpty()) {
				result += "; ";
			}
			result += account.getAccountName() + " | " + account.getAccountNumber() + " | " + account.getStatus()
					+ " | " + Account.format(account.balanceAmount());
		}
		return result;
	}

	private String validateAmount(String value) {
		try {
			if (!value.matches("[0-9]{1,12}([.][0-9]{1,2})?")) {
				return "FAIL: Amount must be a positive number with at most 2 decimal places";
			}
			BigDecimal parsed = new BigDecimal(value);
			if (parsed.signum() <= 0 || parsed.compareTo(new BigDecimal("999999999999.99")) > 0) {
				return "FAIL: Amount must be between 0.01 and 999999999999.99";
			}
			parsed.setScale(2, RoundingMode.UNNECESSARY);
			return null;
		} catch (NumberFormatException | ArithmeticException e) {
			return "FAIL: Amount must be a positive number with at most 2 decimal places";
		}
	}

	// DEPOSIT <AccountType> <Amount>
	private String deposit(CustomerID customerID, String[] parts) {
		if (parts.length != 3) {
			return "FAIL: Type DEPOSIT <AccountType> <Amount>, for example DEPOSIT Savings 50.00";
		}
		String amountError = validateAmount(parts[2]);
		if (amountError != null) {
			return amountError;
		}
		BigDecimal amount = new BigDecimal(parts[2]).setScale(2, RoundingMode.UNNECESSARY);
		Customer customer = customers.get(customerID.getKey());
		Account account = customer.getAccount(parts[1]);
		if (account == null) {
			return "FAIL: Account " + parts[1] + " not found";
		}
		if (account.getStatus() != Account.Status.ACTIVE) {
			return "FAIL: Account must be Active";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		BigDecimal balanceBefore = account.balanceAmount();
		int txCountBefore = account.getTransactions().size();
		account.recordDeposit(amount, LocalDate.now(clock));
		String saveError = saveCustomers();
		if (saveError != null) {
			account.restore(balanceBefore, txCountBefore);
			return saveError;
		}
		return "SUCCESS: New balance is " + Account.format(account.balanceAmount());
	}

	// WITHDRAW <AccountType> <Amount>
	private String withdraw(CustomerID customerID, String[] parts) {
		if (parts.length != 3) {
			return "FAIL: Type WITHDRAW <AccountType> <Amount>, for example WITHDRAW Savings 50.00";
		}
		String amountError = validateAmount(parts[2]);
		if (amountError != null) {
			return amountError;
		}
		BigDecimal amount = new BigDecimal(parts[2]).setScale(2, RoundingMode.UNNECESSARY);
		Customer customer = customers.get(customerID.getKey());
		Account account = customer.getAccount(parts[1]);
		if (account == null) {
			return "FAIL: Account " + parts[1] + " not found";
		}
		if (account.getStatus() != Account.Status.ACTIVE) {
			return "FAIL: Account must be Active";
		}
		if (account.balanceAmount().compareTo(amount) < 0) {
			return "FAIL: Not enough money";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		BigDecimal balanceBefore = account.balanceAmount();
		int txCountBefore = account.getTransactions().size();
		account.recordWithdrawal(amount, LocalDate.now(clock));
		String saveError = saveCustomers();
		if (saveError != null) {
			account.restore(balanceBefore, txCountBefore);
			return saveError;
		}
		return "SUCCESS: New balance is " + Account.format(account.balanceAmount());
	}

	// All commands hold the bank lock, so no request observes half a transfer.
	private String transfer(CustomerID customerID, String[] parts) {
		if (parts.length != 4) {
			return "FAIL: Type TRANSFER <FromType> <ReceivingAccountNumber> <Amount>";
		}
		String amountError = validateAmount(parts[3]);
		if (amountError != null) {
			return amountError;
		}
		BigDecimal amount = new BigDecimal(parts[3]).setScale(2, RoundingMode.UNNECESSARY);
		Customer payer = customers.get(customerID.getKey());
		Account from = payer.getAccount(parts[1]);
		if (from == null) {
			return "FAIL: Source account not found";
		}
		Account to = null;
		Customer receiver = null;
		for (Customer candidate : customers.values()) {
			for (Account account : candidate.getAccounts()) {
				if (parts[2].equals(account.getAccountNumber())) {
					to = account;
					receiver = candidate;
				}
			}
		}
		if (to == null) {
			return "FAIL: Receiving account not found";
		}
		if (from == to) {
			return "FAIL: Source and receiving accounts must be different";
		}
		if (!from.isActive()) {
			return "FAIL: Your " + from.getAccountName() + " account is " + from.getStatus()
					+ ". Only Active accounts can send money";
		}
		if (!to.canReceiveTransfer()) {
			return "FAIL: The receiving account cannot receive money";
		}
		if (from.balanceAmount().compareTo(amount) < 0) {
			return "FAIL: Not enough money";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		BigDecimal fromBefore = from.balanceAmount();
		BigDecimal toBefore = to.balanceAmount();
		int fromCount = from.getTransactions().size();
		int toCount = to.getTransactions().size();
		LocalDate date = LocalDate.now(clock);
		from.recordTransfer(amount.negate(), date, to.getAccountNumber());
		to.recordTransfer(amount, date, from.getAccountNumber());
		String error = saveCustomers();
		if (error != null) {
			from.restore(fromBefore, fromCount);
			to.restore(toBefore, toCount);
			return error;
		}
		return "SUCCESS";
	}

	private boolean containsFileSeparator(String value) {
		return value.chars().anyMatch(c -> ",;#|~:".indexOf(c) >= 0);
	}

	// returns null on success, or a FAIL message on failure
	private String saveCustomers() {
		try {
			database.save(customers);
			return null;
		} catch (IOException e) {
			System.out.println("ERROR: could not save customers: " + e.getMessage());
			return "FAIL: Your details could not be saved, please try again later";
		}
	}

}
