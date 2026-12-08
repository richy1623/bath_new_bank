package newbank.server;

import lombok.Getter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.math.BigDecimal;
import java.math.RoundingMode;

import newbank.server.loans.client.LoanClientOperations;
import newbank.server.loans.models.LoanRequest;
import newbank.server.loans.services.LoanService;

public class NewBank {

	// The tracked SQLite database lives in the folder the server is started from.
	private static final String DATABASE_FILE = "newbank.db";
	private static final String LEGACY_CUSTOMERS_FILE = "customers_database_2.txt";

	private static class Holder {
		static final NewBank BANK = new NewBank(DATABASE_FILE);
	}
	private HashMap<String, Customer> customers;
	private CustomerDatabase database;
	// false if the database exists but couldn't be loaded. Saving is then switched
	// off, so the empty customer list in memory never overwrites the stored data.
	private boolean canSave = true;
	// the ID the next registered customer will get (one more than the highest ID so
	// far)
	@Getter
	private int nextId = 1;
	private final Clock clock;

	private LoanClientOperations loanClientOperations;

	// account numbers are customer ID * 100 + position, so a 100th account would
	// get the next customer's first number (closed accounts keep their numbers)
	private static final int MAX_ACCOUNTS = 99;

	// created when the file has no staff user, so the bank always has one
	static final String DEFAULT_STAFF_USERNAME = "Staff";
	static final String DEFAULT_STAFF_PASSWORD = "staff123";

	// shown to staff when they log in and when they type MENU; one line, like every
	// other reply
	static final String STAFF_MENU = "Staff menu: PENDING, APPROVE <AccountNumber>, REJECT <AccountNumber>, "
			+ "PENDINGLOANS, APPROVELOAN <LoanId>, REJECTLOAN <LoanId>, "
			+ "LOOKUP <Query>, SETSTATUS <AccountNumber> <Status>, MENU, LOGOUT";

	// only these account types may be created with NEWACCOUNT
	private static final String[] VALID_ACCOUNT_TYPES = {"Savings", "Cheque", "Investment"};

	// loans use the loan code in newbank.server.loans (LoanService and
	// LoanRequest).
	// That code has its own Customer class, so each bank customer who applies gets
	// a matching loans Customer, found by username. Its full name is written out
	// below because it would clash with newbank.server.Customer.
	private static final String LOANS_FILE = "loans_database.txt";
	static final BigDecimal MIN_LOAN = new BigDecimal("100.00");
	static final BigDecimal MAX_LOAN = new BigDecimal("1000.00");
	static final int MIN_LOAN_MONTHS = 3;
	static final int MAX_LOAN_MONTHS = 24;
	// every loan gets this fixed rate for now (5%); it is saved with each loan
	static final BigDecimal LOAN_INTEREST_RATE = new BigDecimal("0.05");
	private final HashMap<String, newbank.server.loans.models.Customer> loanCustomers = new HashMap<>();
	// the same loans Customers, for LoanService (which works on a list)
	private final List<newbank.server.loans.models.Customer> loanCustomerList = new ArrayList<>();
	private final LoanService loanService = new LoanService(loanCustomerList);
	private LoanDatabase loanDatabase;
	// false if loan data couldn't be loaded, so it is never overwritten; customers
	// can still bank, but not apply for loans
	private boolean canSaveLoans = true;

	// package-private (not private) so the tests can create a bank that uses a
	// temporary file
	NewBank(String customersFile) {
		this(customersFile, Clock.systemDefaultZone());
		loanClientOperations = new LoanClientOperations();
	}

	NewBank(String customersFile, Clock clock) {
		this.clock = clock;
		customers = new HashMap<>();
		database = new CustomerDatabase(customersFile);
		boolean databaseExisted = database.exists();
		// Load saved customers. An empty SQLite database imports legacy data or is
		// left empty. Other file formats retain the demo data used by the tests.
		if (databaseExisted) {
			try {
				customers = database.load();
				updateNextId();
			} catch (IOException e) {
				canSave = false;
				System.out.println("ERROR: could not load customers: " + e.getMessage());
				System.out.println("Saving is switched off so " + customersFile + " is not overwritten. "
						+ "Fix or remove the file and restart the server.");
			}
		}
		if (canSave && customers.isEmpty()) {
			boolean hasLegacyCustomers = false;
			if (database.isSqlite()) {
				Path legacyCustomers = Paths.get(customersFile).toAbsolutePath().resolveSibling(LEGACY_CUSTOMERS_FILE);
				hasLegacyCustomers = Files.isRegularFile(legacyCustomers);
				if (hasLegacyCustomers) {
					try {
						customers = new CustomerDatabase(legacyCustomers.toString()).load();
					} catch (IOException e) {
						canSave = false;
						System.out.println("ERROR: could not import customers: " + e.getMessage());
					}
				}
			}
			if (canSave && customers.isEmpty()) {
				if (!database.isSqlite()) {
					addTestData();
				}
			} else if (canSave) {
				updateNextId();
			}
			if (canSave) {
				try {
					database.save(customers);
				} catch (IOException e) {
					System.out.println("ERROR: could not initialize " + customersFile + ": " + e.getMessage());
				}
			}
		}
		if (!database.isSqlite() || !customers.isEmpty()) {
			addDefaultStaffIfMissing();
		}
		String loansFile = database.isSqlite()
				? customersFile
				: Paths.get(customersFile).resolveSibling(LOANS_FILE).toString();
		loadLoans(loansFile);
	}

	private void updateNextId() {
		for (Customer customer : customers.values()) {
			if (customer.getId() >= nextId) {
				nextId = customer.getId() + 1;
			}
		}
	}

	// Loads loan rows from SQLite, or imports the legacy loans file when needed.
	private void loadLoans(String loansFile) {
		loanDatabase = new LoanDatabase(loansFile);
		if (database.isSqlite()) {
			Path legacyLoans = Paths.get(loansFile).toAbsolutePath().resolveSibling(LOANS_FILE);
			try {
				if (loanDatabase.isEmpty() && Files.isRegularFile(legacyLoans)) {
					new LoanDatabase(legacyLoans.toString()).load(this::loanCustomer);
					loanDatabase.save(loanCustomers);
					return;
				}
			} catch (IOException e) {
				canSaveLoans = false;
				System.out.println("ERROR: could not import loans: " + e.getMessage());
				return;
			}
		}
		if (!loanDatabase.exists()) {
			return;
		}
		if (!canSave) {
			// customers couldn't be loaded, so their loans can't be matched to them
			canSaveLoans = false;
			return;
		}
		try {
			loanDatabase.load(this::loanCustomer);
		} catch (IOException e) {
			canSaveLoans = false;
			System.out.println("ERROR: could not load loans: " + e.getMessage());
			System.out.println("Saving loans is switched off so " + loansFile + " is not overwritten. "
					+ "Fix or remove the file and restart the server.");
		}
	}

	// the loans Customer for this username, made the first time it's needed; null
	// if there is no such customer
	private newbank.server.loans.models.Customer loanCustomer(String userName) {
		newbank.server.loans.models.Customer loanCustomer = loanCustomers.get(userName);
		Customer customer = customers.get(userName);
		if (loanCustomer == null && customer != null) {
			loanCustomer = new newbank.server.loans.models.Customer((long) customer.getId(), customer.getFullName(),
					null, new ArrayList<>(), new ArrayList<>());
			loanCustomers.put(userName, loanCustomer);
			loanCustomerList.add(loanCustomer);
		}
		return loanCustomer;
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
		Customer staff = new Customer(nextId++, "Staff", DEFAULT_STAFF_PASSWORD, DEFAULT_STAFF_USERNAME);
		staff.setRole(Customer.Role.STAFF);
		customers.put(DEFAULT_STAFF_USERNAME, staff);
		String saveError = saveCustomers();
		if (saveError != null) {
			System.out.println("WARNING: the staff user is only kept until the server stops");
		}
	}

	private void addTestData() {
		// test customers get IDs 1-3 and have no full name or password
		Customer bhagy = new Customer(nextId++, "Bhagy", "", "Bhagy");
		Account bhagySavings = new Account("Savings", 1000.0);
		bhagySavings.addTransaction(new Transaction(1000.0, LocalDate.now(clock), "Opening"));
		bhagy.addAccount(bhagySavings);
		customers.put("Bhagy", bhagy);

		Customer christina = new Customer(nextId++, "Christina", "", "Christina");
		Account christinaSavings = new Account("Savings", 1500.0);
		christinaSavings.addTransaction(new Transaction(1500.0, LocalDate.now(clock), "Opening"));
		christina.addAccount(christinaSavings);
		customers.put("Christina", christina);

		Customer john = new Customer(nextId++, "John", "", "John");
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

	synchronized boolean isStaff(CustomerID customer) {
		Customer c = customer == null ? null : customers.get(customer.getKey());
		return c != null && c.isStaff();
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

		java.util.List<String> passwordErrors = PasswordSecurity.validate(password);
		if (!passwordErrors.isEmpty()) {
			return "FAIL: Password is not secure enough: " + String.join(" ", passwordErrors);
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
		Customer newCustomer = new Customer(nextId++, fullName, password, userName);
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
		if ("PENDINGLOANS".equals(command) || "APPROVELOAN".equals(command) || "REJECTLOAN".equals(command)) {
			if (!isStaff) {
				return "FAIL: Only staff can review loans";
			}
			return "PENDINGLOANS".equals(command) ? pendingLoans(parts) : reviewLoan(parts);
		}
		if ("LOOKUP".equals(command)) {
			return isStaff ? lookupCustomer(trimmed) : "FAIL: Only staff can look up customers";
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
				return loanClientOperations.process(customers.get(customer.getKey()), parts);
			case "APPLYLOAN" :
				return applyLoan(customer, parts);
			case "MYLOANS" :
				return myLoans(customer, parts);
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

	// LOOKUP <Query>, staff only: finds non-staff customers by account number,
	// username or full name (including partial names and spaces) and shows their
	// details, accounts, balances and loans on one line.
	private String lookupCustomer(String trimmedRequest) {
		String query = trimmedRequest.substring("LOOKUP".length()).trim();
		if (query.isEmpty()) {
			return "FAIL: Type LOOKUP <Query>, for example LOOKUP 00000101";
		}
		String queryLower = query.toLowerCase(Locale.ROOT);
		TreeMap<Integer, String> matches = new TreeMap<>();
		for (Map.Entry<String, Customer> entry : customers.entrySet()) {
			String userName = entry.getKey();
			Customer customer = entry.getValue();
			if (customer.isStaff()) {
				continue;
			}
			if (matchesQuery(userName, customer, query, queryLower)) {
				matches.put(customer.getId(), formatCustomerSummary(userName, customer));
			}
		}
		return matches.isEmpty() ? "No matching customers" : String.join(" || ", matches.values());
	}

	private boolean matchesQuery(String userName, Customer customer, String query, String queryLower) {
		for (Account account : customer.getAccounts()) {
			if (query.equals(account.getAccountNumber())) {
				return true;
			}
		}
		if (userName.equalsIgnoreCase(query)) {
			return true;
		}
		String fullName = customer.getFullName();
		return fullName != null && !fullName.trim().isEmpty() && fullName.toLowerCase(Locale.ROOT).contains(queryLower);
	}

	private String formatCustomerSummary(String userName, Customer customer) {
		String fullName = (customer.getFullName() == null || customer.getFullName().trim().isEmpty())
				? "-"
				: customer.getFullName();
		String header = "Customer: " + fullName + " (Username: " + userName + ", ID: " + customer.getId() + ")";

		List<String> accountParts = new ArrayList<>();
		for (Account account : customer.getAccounts()) {
			String entry = account.getAccountName() + " " + account.getAccountNumber() + " (" + account.getStatus()
					+ "): " + Account.format(account.balanceAmount());
			if (account.isLoan()) {
				String terms = loanTerms(userName, account.getAccountNumber());
				if (!terms.isEmpty()) {
					entry += " (" + terms.substring(3).replace(" | ", ", ") + ")";
				}
			}
			accountParts.add(entry);
		}
		String accountsSummary = "Accounts: " + (accountParts.isEmpty() ? "None" : String.join("; ", accountParts));

		newbank.server.loans.models.Customer loanCustomer = loanCustomers.get(userName);
		TreeMap<Long, String> loanParts = new TreeMap<>();
		if (loanCustomer != null) {
			for (LoanRequest loan : loanCustomer.getLoanRequests()) {
				String status = LoanDatabase.status(loan);
				String details = "#" + loan.getLoanRequestId() + " " + loan.getRequestedAmount().toPlainString();
				if (loan.isApproved()) {
					details += " owed " + loan.getCurrentDebt().toPlainString();
				}
				if (loan.getTermMonths() != null) {
					details += " (" + loan.getTermMonths() + " months, " + status + ")";
				} else {
					details += " (" + status + ")";
				}
				loanParts.put(loan.getLoanRequestId(), details);
			}
		}
		String loansSummary = "Loans: " + (loanParts.isEmpty() ? "None" : String.join("; ", loanParts.values()));

		return header + " | " + accountsSummary + " | " + loansSummary;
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
			if (account.isLoan()) {
				result += loanTerms(customerID.getKey(), account.getAccountNumber());
			}
		}
		return result;
	}

	// " | <rate>% a year | <Months> months" for a Loan account, from the loan it
	// was opened for (the rate and term are kept with the loan row)
	private String loanTerms(String userName, String loanAccountNumber) {
		newbank.server.loans.models.Customer loanCustomer = loanCustomers.get(userName);
		if (loanCustomer != null) {
			for (LoanRequest loan : loanCustomer.getLoanRequests()) {
				if (loanAccountNumber.equals(loan.getLoanAccountNumber())) {
					return " | " + loan.getInterestRate().movePointRight(2).stripTrailingZeros().toPlainString()
							+ "% a year | " + loan.getTermMonths() + " months";
				}
			}
		}
		return "";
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

	// APPLYLOAN <Amount> <Months> <AccountType>: saves a Pending loan application.
	// The account is where the money is paid in when staff approve it.
	private String applyLoan(CustomerID customerID, String[] parts) {
		if (parts.length != 4) {
			return "FAIL: Type APPLYLOAN <Amount> <Months> <AccountType>, for example APPLYLOAN 500 12 Savings";
		}
		if (!parts[1].matches("[0-9]{1,12}([.][0-9]{1,2})?")) {
			return "FAIL: Amount must be a positive number with at most 2 decimal places";
		}
		BigDecimal amount = new BigDecimal(parts[1]).setScale(2, RoundingMode.UNNECESSARY);
		if (amount.compareTo(MIN_LOAN) < 0 || amount.compareTo(MAX_LOAN) > 0) {
			return "FAIL: Loan amount must be between " + MIN_LOAN + " and " + MAX_LOAN;
		}
		if (!parts[2].matches("[0-9]{1,3}") || Integer.parseInt(parts[2]) < MIN_LOAN_MONTHS
				|| Integer.parseInt(parts[2]) > MAX_LOAN_MONTHS) {
			return "FAIL: Term must be a whole number of months from " + MIN_LOAN_MONTHS + " to " + MAX_LOAN_MONTHS;
		}
		int months = Integer.parseInt(parts[2]);
		Account account = customers.get(customerID.getKey()).getAccount(parts[3]);
		if (account == null) {
			return "FAIL: Account " + parts[3] + " not found";
		}
		if (account.isLoan()) {
			return "FAIL: Loans can't be paid into a Loan account";
		}
		if (!account.isActive()) {
			return "FAIL: Your " + account.getAccountName() + " account is " + account.getStatus()
					+ ". Loans can only be paid into an Active account";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		if (!canSaveLoans) {
			return "FAIL: Loan data could not be loaded, so applications cannot be saved right now";
		}
		newbank.server.loans.models.Customer loanCustomer = loanCustomer(customerID.getKey());
		LoanRequest loan = loanService.newLoanRequest(loanCustomer, amount, LOAN_INTEREST_RATE, months,
				account.getAccountNumber());
		try {
			loanDatabase.save(loanCustomers);
		} catch (IOException e) {
			// undo, so the customer is never told it's saved when it would be lost on
			// restart
			loanCustomer.getLoanRequests().remove(loan);
			System.out.println("ERROR: could not save loans: " + e.getMessage());
			return "FAIL: Your details could not be saved, please try again later";
		}
		return "SUCCESS: Loan application " + loan.getLoanRequestId() + " is Pending";
	}

	// PENDINGLOANS, staff only: every Pending loan application on one line, oldest
	// first, as "<LoanId> | <Username> | <Amount> | <Months> months |
	// <AccountNumber>"
	private String pendingLoans(String[] parts) {
		if (parts.length != 1) {
			return "FAIL: Type PENDINGLOANS";
		}
		TreeMap<Long, String> pending = new TreeMap<>();
		for (Map.Entry<String, newbank.server.loans.models.Customer> entry : loanCustomers.entrySet()) {
			for (LoanRequest loan : entry.getValue().getLoanRequests()) {
				if (loan.isPending()) {
					pending.put(loan.getLoanRequestId(),
							loan.getLoanRequestId() + " | " + entry.getKey() + " | "
									+ loan.getRequestedAmount().toPlainString() + " | " + loan.getTermMonths()
									+ " months | " + loan.getAccountNumber());
				}
			}
		}
		return pending.isEmpty() ? "No pending loans" : String.join("; ", pending.values());
	}

	// APPROVELOAN <LoanId> and REJECTLOAN <LoanId>, staff only: decide on a
	// Pending loan through LoanService (studyCredit() approves, rejectLoan()
	// rejects). Approving also opens a Loan account and pays the money in (see
	// approveLoan). The customer sees the decision in MYLOANS.
	private String reviewLoan(String[] parts) {
		String command = parts[0];
		if (parts.length != 2) {
			return "FAIL: Type " + command + " <LoanId>, for example " + command + " 1";
		}
		LoanRequest loan = parts[1].matches("[0-9]{1,18}")
				? loanService.getLoanRequest(Long.parseLong(parts[1]))
				: null;
		if (loan == null) {
			return "FAIL: Loan " + parts[1] + " not found";
		}
		if (!loan.isPending()) {
			return "FAIL: Loan " + parts[1] + " is " + LoanDatabase.status(loan)
					+ ". Only Pending loans can be approved or rejected";
		}
		if (!canSaveLoans) {
			return "FAIL: Loan data could not be loaded, so decisions cannot be saved right now";
		}
		if ("APPROVELOAN".equals(command)) {
			return approveLoan(loan);
		}
		loanService.rejectLoan(loan.getLoanRequestId());
		try {
			loanDatabase.save(loanCustomers);
		} catch (IOException e) {
			// put it back to Pending, so staff are never told it's saved when it isn't
			loan.undoDecision();
			System.out.println("ERROR: could not save loans: " + e.getMessage());
			return "FAIL: Your details could not be saved, please try again later";
		}
		return "SUCCESS";
	}

	// APPROVELOAN for a Pending loan:
	// 1. the payout account chosen at APPLYLOAN must still exist and be Active
	// 2. the loan is approved and a Loan account is opened for the customer, with
	// the amount owed (amount plus interest, LoanService.amountOwed()) as its
	// balance; the loan row links the loan to it and keeps its rate and term
	// 3. the amount borrowed is paid into the payout account as a transaction
	// Both files are saved. If either save fails, all of it is undone, so staff
	// are never told it worked when it didn't.
	private String approveLoan(LoanRequest loan) {
		String id = String.valueOf(loan.getLoanRequestId());
		String userName = null;
		for (Map.Entry<String, newbank.server.loans.models.Customer> entry : loanCustomers.entrySet()) {
			if (entry.getValue() == loan.getCustomer()) {
				userName = entry.getKey();
			}
		}
		Customer customer = customers.get(userName);
		Account payout = null;
		for (Account a : customer.getAccounts()) {
			if (a.getAccountNumber().equals(loan.getAccountNumber())) {
				payout = a;
			}
		}
		if (payout == null) {
			return "FAIL: Loan " + id + " can't be paid into account " + loan.getAccountNumber()
					+ ", because it no longer exists. Reject the loan instead";
		}
		if (!payout.isActive()) {
			return "FAIL: Loan " + id + " can't be paid into account " + loan.getAccountNumber() + ", because it is "
					+ payout.getStatus() + ". Make it Active or reject the loan";
		}
		if (customer.getAccounts().size() >= MAX_ACCOUNTS) {
			return "FAIL: " + userName + " cannot open any more accounts, so the Loan account can't be created";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		BigDecimal payoutBefore = payout.balanceAmount();
		int payoutCountBefore = payout.getTransactions().size();
		LocalDate date = LocalDate.now(clock);

		loanService.studyCredit(loan.getLoanRequestId());
		BigDecimal owed = loanService.amountOwed(loan);
		Account loanAccount = new Account(Account.LOAN_TYPE, owed);
		loanAccount.addTransaction(new Transaction(owed, date, "Loan " + id));
		customer.addAccount(loanAccount);
		loan.startLoan(owed, loanAccount.getAccountNumber());
		payout.recordTransfer(loan.getRequestedAmount(), date, "Loan " + id);

		Account payoutAccount = payout;
		Runnable undo = () -> {
			customer.getAccounts().remove(loanAccount);
			payoutAccount.restore(payoutBefore, payoutCountBefore);
			loan.undoDecision();
		};
		String saveError = saveCustomers();
		if (saveError != null) {
			undo.run();
			return saveError;
		}
		try {
			loanDatabase.save(loanCustomers);
		} catch (IOException e) {
			undo.run();
			System.out.println("ERROR: could not save loans: " + e.getMessage());
			// the customers file already has the Loan account, so save it again without
			if (saveCustomers() != null) {
				System.out.println("ERROR: the customer record still has the Loan account and payment for loan " + id
						+ ", but the loan row is Pending in " + database.getFileName());
			}
			return "FAIL: Your details could not be saved, please try again later";
		}
		return "SUCCESS";
	}

	// MYLOANS: the customer's loan applications, oldest first, as
	// "<LoanId> | <Amount> | <Months> months | <AccountNumber> | <Status>"
	private String myLoans(CustomerID customerID, String[] parts) {
		if (parts.length != 1) {
			return "FAIL: Type MYLOANS";
		}
		newbank.server.loans.models.Customer loanCustomer = loanCustomers.get(customerID.getKey());
		if (loanCustomer == null || loanCustomer.getLoanRequests().isEmpty()) {
			return "No loan applications";
		}
		TreeMap<Long, String> loans = new TreeMap<>();
		for (LoanRequest loan : loanCustomer.getLoanRequests()) {
			loans.put(loan.getLoanRequestId(),
					loan.getLoanRequestId() + " | " + loan.getRequestedAmount().toPlainString() + " | "
							+ loan.getTermMonths() + " months | " + loan.getAccountNumber() + " | "
							+ LoanDatabase.status(loan));
		}
		return String.join("; ", loans.values());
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
		if (account.isLoan()) {
			// DEPOSIT Loan <Amount> repays with cash; it uses the oldest open Loan
			// account (TRANSFER to a Loan account's number picks a specific one)
			String repaymentError = checkRepayment(account, amount);
			return repaymentError != null ? repaymentError : repayLoan(account, amount, null);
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
		if (account.isLoan()) {
			return "FAIL: Loan accounts can't be used for withdrawals";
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
		if (from.isLoan()) {
			return "FAIL: Loan accounts can't be used to send money";
		}
		// a transfer into a Loan account is a repayment, and only its owner can make it
		if (to.isLoan() && receiver != payer) {
			return "FAIL: You can only repay your own loans";
		}
		if (!from.isActive()) {
			return "FAIL: Your " + from.getAccountName() + " account is " + from.getStatus()
					+ ". Only Active accounts can send money";
		}
		if (to.isLoan()) {
			String repaymentError = checkRepayment(to, amount);
			if (repaymentError != null) {
				return repaymentError;
			}
		} else if (!to.canReceiveTransfer()) {
			return "FAIL: The receiving account cannot receive money";
		}
		if (from.balanceAmount().compareTo(amount) < 0) {
			return "FAIL: Not enough money";
		}
		if (to.isLoan()) {
			return repayLoan(to, amount, from);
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

	// the loan a Loan account was opened for, or null
	private LoanRequest loanForAccount(String loanAccountNumber) {
		for (newbank.server.loans.models.Customer loanCustomer : loanCustomerList) {
			for (LoanRequest loan : loanCustomer.getLoanRequests()) {
				if (loanAccountNumber.equals(loan.getLoanAccountNumber())) {
					return loan;
				}
			}
		}
		return null;
	}

	// checks a repayment into a Loan account before anything changes; null if it
	// can go ahead. Paying more than is owed is refused.
	private String checkRepayment(Account loanAccount, BigDecimal amount) {
		if (loanAccount.getStatus() == Account.Status.CLOSED) {
			return "FAIL: This loan is already repaid";
		}
		if (!loanAccount.isActive()) {
			return "FAIL: This Loan account is " + loanAccount.getStatus() + ", so it can't be repaid right now";
		}
		LoanRequest loan = loanForAccount(loanAccount.getAccountNumber());
		if (loan == null) {
			return "FAIL: No loan was found for Loan account " + loanAccount.getAccountNumber();
		}
		if (amount.compareTo(loanAccount.balanceAmount()) > 0) {
			return "FAIL: That is more than the " + Account.format(loanAccount.balanceAmount()) + " owed on this loan";
		}
		if (!canSave) {
			return "FAIL: Customer data could not be loaded, so changes cannot be saved right now";
		}
		if (!canSaveLoans) {
			return "FAIL: Loan data could not be loaded, so repayments cannot be saved right now";
		}
		return null;
	}

	// repays <amount> of the loan behind a Loan account, from another account
	// (TRANSFER) or with cash (DEPOSIT, source is null). Call checkRepayment first.
	// 1. LoanService.makePayment() reduces the loan's debt and records the
	// payment; it closes the loan when nothing is owed
	// 2. the money leaves the source account, and the Loan account's balance (what
	// is owed) goes down by the same amount, both recorded as transactions
	// 3. a Loan account that reaches 0 is Closed, and MYLOANS shows the loan as
	// Repaid
	// Both files are saved, but if either save fails, all of it is undone.
	private String repayLoan(Account loanAccount, BigDecimal amount, Account source) {
		LoanRequest loan = loanForAccount(loanAccount.getAccountNumber());
		BigDecimal loanBalanceBefore = loanAccount.balanceAmount();
		int loanCountBefore = loanAccount.getTransactions().size();
		Account.Status loanStatusBefore = loanAccount.getStatus();
		BigDecimal sourceBefore = source == null ? null : source.balanceAmount();
		int sourceCountBefore = source == null ? 0 : source.getTransactions().size();
		LocalDate date = LocalDate.now(clock);

		// makePayment takes the money from one of the loan code's own accounts, so
		// it is given one holding exactly the amount being paid
		newbank.server.loans.models.LoanPayment payment;
		try {
			payment = loanService.makePayment(loan.getLoanRequestId(), amount,
					new newbank.server.loans.models.Account(null, loan.getCustomer(), amount));
		} catch (IllegalArgumentException e) {
			// e.g. the loans file and the Loan account disagree about what is owed;
			// nothing has changed yet
			return "FAIL: " + e.getMessage();
		}
		if (source != null) {
			source.recordTransfer(amount.negate(), date, loanAccount.getAccountNumber());
		}
		loanAccount.recordTransfer(amount.negate(), date, source == null ? "Repayment" : source.getAccountNumber());
		if (loanAccount.balanceAmount().signum() == 0) {
			loanAccount.setStatus(Account.Status.CLOSED);
		}

		Runnable undo = () -> {
			loan.undoPayment(payment);
			loanAccount.restore(loanBalanceBefore, loanCountBefore);
			loanAccount.restoreStatus(loanStatusBefore);
			if (source != null) {
				source.restore(sourceBefore, sourceCountBefore);
			}
		};
		String saveError = saveCustomers();
		if (saveError != null) {
			undo.run();
			return saveError;
		}
		try {
			loanDatabase.save(loanCustomers);
		} catch (IOException e) {
			undo.run();
			System.out.println("ERROR: could not save loans: " + e.getMessage());
			if (saveCustomers() != null) {
				System.out.println("ERROR: the customer record still has the repayment for loan "
						+ loan.getLoanRequestId() + ", but the loan row is missing from " + database.getFileName());
			}
			return "FAIL: Your details could not be saved, please try again later";
		}
		if (loanAccount.getStatus() == Account.Status.CLOSED) {
			return "SUCCESS: Loan " + loan.getLoanRequestId() + " is fully repaid";
		}
		return "SUCCESS: You now owe " + Account.format(loanAccount.balanceAmount()) + " on loan "
				+ loan.getLoanRequestId();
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
