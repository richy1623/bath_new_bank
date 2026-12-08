package newbank.server;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import newbank.server.loans.models.LoanRequest;

/**
 * Saves and loads loan applications. A .db path uses SQLite; other paths retain
 * the plain text format for legacy imports and file-backed tests.
 *
 * File format: one loan per line
 * id,username,amount,currentDebt,interestRate,termMonths,accountNumber,status,loanAccountNumber
 * e.g. 1,alice,500.00,500.00,0.05,12,00000101,PENDING,
 * 1,alice,500.00,525.00,0.05,12,00000101,APPROVED,00000102
 *
 * The status is PENDING, APPROVED, REPAID or REJECTED. An approved loan is
 * active until its debt is paid off, and is then saved as REPAID.
 * loanAccountNumber is the Loan account made on approval (empty until then);
 * lines saved before it existed have only 8 fields. Loan payments are not saved
 * yet, because the server has no command to make one.
 *
 * Both methods throw IOException when something goes wrong. SQLite saves use a
 * transaction; legacy text saves use a temporary file and atomic move.
 */
public class LoanDatabase {

	private final String fileName;

	public LoanDatabase(String fileName) {
		this.fileName = fileName;
	}

	public boolean exists() {
		return new File(fileName).exists();
	}

	private boolean isSqlite() {
		return SqliteDatabase.isDatabaseFile(fileName);
	}

	boolean isEmpty() throws IOException {
		if (!isSqlite()) {
			return !exists() || new File(fileName).length() == 0;
		}
		try (Connection connection = SqliteDatabase.open(fileName);
				Statement statement = connection.createStatement();
				ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM loans")) {
			return rows.next() && rows.getLong(1) == 0;
		} catch (SQLException e) {
			throw new IOException("Failed to check loans in " + fileName, e);
		}
	}

	// Pending, Approved, Repaid or Rejected, as customers see it (saved in
	// capitals). Repaid is an approved loan whose debt has been paid off.
	public static String status(LoanRequest loan) {
		if (loan.isPending()) {
			return "Pending";
		}
		if (!loan.isApproved()) {
			return "Rejected";
		}
		return loan.isActive() ? "Approved" : "Repaid";
	}

	// loanCustomers: each username and the loan code's Customer that holds their
	// loans
	public void save(Map<String, newbank.server.loans.models.Customer> loanCustomers) throws IOException {
		if (isSqlite()) {
			saveSqlite(loanCustomers);
			return;
		}
		Path target = new File(fileName).toPath();
		if (Files.isDirectory(target)) {
			throw new IOException(fileName + " is a directory");
		}
		Path temp = Files.createTempFile(target.toAbsolutePath().getParent(), "loans", ".tmp");
		try {
			try (BufferedWriter file = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
				for (Map.Entry<String, newbank.server.loans.models.Customer> entry : loanCustomers.entrySet()) {
					for (LoanRequest loan : entry.getValue().getLoanRequests()) {
						file.write(loan.getLoanRequestId() + "," + entry.getKey() + ","
								+ loan.getRequestedAmount().toPlainString() + ","
								+ loan.getCurrentDebt().toPlainString() + "," + loan.getInterestRate().toPlainString()
								+ "," + loan.getTermMonths() + "," + loan.getAccountNumber() + ","
								+ status(loan).toUpperCase() + ","
								+ (loan.getLoanAccountNumber() == null ? "" : loan.getLoanAccountNumber()));
						file.newLine();
					}
				}
			}
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	private void saveSqlite(Map<String, newbank.server.loans.models.Customer> loanCustomers) throws IOException {
		try (Connection connection = SqliteDatabase.open(fileName)) {
			connection.setAutoCommit(false);
			try (Statement clear = connection.createStatement()) {
				clear.executeUpdate("DELETE FROM loans");
			}
			try (PreparedStatement insert = connection
					.prepareStatement("INSERT INTO loans(loan_id, username, payload) VALUES (?, ?, ?)")) {
				for (Map.Entry<String, newbank.server.loans.models.Customer> entry : loanCustomers.entrySet()) {
					for (LoanRequest loan : entry.getValue().getLoanRequests()) {
						String line = loan.getLoanRequestId() + "," + entry.getKey() + ","
								+ loan.getRequestedAmount().toPlainString() + ","
								+ loan.getCurrentDebt().toPlainString() + "," + loan.getInterestRate().toPlainString()
								+ "," + loan.getTermMonths() + "," + loan.getAccountNumber() + ","
								+ status(loan).toUpperCase() + ","
								+ (loan.getLoanAccountNumber() == null ? "" : loan.getLoanAccountNumber());
						insert.setLong(1, loan.getLoanRequestId());
						insert.setString(2, entry.getKey());
						insert.setString(3, line);
						insert.addBatch();
					}
				}
				insert.executeBatch();
			}
			connection.commit();
		} catch (SQLException e) {
			throw new IOException("Failed to save loans to " + fileName, e);
		}
	}

	// customerFor gives the loan code's Customer for a username, or null if there
	// is no such customer. Every line is read before any loan is added, so a
	// damaged file adds nothing.
	public void load(Function<String, newbank.server.loans.models.Customer> customerFor) throws IOException {
		List<newbank.server.loans.models.Customer> owners = new ArrayList<>();
		List<LoanRequest> loans = new ArrayList<>();
		HashSet<Long> ids = new HashSet<>();
		List<String> lines = readLines();
		for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
			String line = lines.get(lineIndex);
			int lineNumber = lineIndex + 1;
			if (line.trim().isEmpty()) {
				continue;
			}
			try {
				String[] fields = line.split(",", -1);
				if (fields.length != 8 && fields.length != 9) {
					throw new IllegalArgumentException("it should have 9 fields");
				}
				long id = Long.parseLong(fields[0]);
				if (id <= 0 || !ids.add(id)) {
					throw new IllegalArgumentException("the loan ID must be positive and unique");
				}
				newbank.server.loans.models.Customer owner = customerFor.apply(fields[1]);
				if (owner == null) {
					throw new IllegalArgumentException("there is no customer called " + fields[1]);
				}
				BigDecimal amount = new BigDecimal(fields[2]);
				BigDecimal debt = new BigDecimal(fields[3]);
				BigDecimal rate = new BigDecimal(fields[4]);
				int term = Integer.parseInt(fields[5]);
				if (amount.signum() <= 0 || debt.signum() < 0 || rate.signum() <= 0 || term <= 0) {
					throw new IllegalArgumentException("amount, rate and term must be positive");
				}
				if (!fields[6].matches("[0-9]+")) {
					throw new IllegalArgumentException("the account number must contain only digits");
				}
				boolean pending = fields[7].equals("PENDING");
				boolean repaid = fields[7].equals("REPAID");
				boolean approved = fields[7].equals("APPROVED") || repaid;
				if (!pending && !approved && !fields[7].equals("REJECTED")) {
					throw new IllegalArgumentException("unknown status " + fields[7]);
				}
				if (repaid && debt.signum() != 0) {
					throw new IllegalArgumentException("a repaid loan must owe 0");
				}
				String loanAccount = fields.length == 9 && !fields[8].isEmpty() ? fields[8] : null;
				if (loanAccount != null && (!approved || !loanAccount.matches("[0-9]+"))) {
					throw new IllegalArgumentException(
							"only an approved loan has a Loan account, and its number must contain only digits");
				}
				boolean active = approved && debt.signum() > 0;
				LoanRequest loan = new LoanRequest(id, owner, amount, debt, rate, active, approved, pending,
						new ArrayList<>());
				loan.setApplicationDetails(term, fields[6]);
				if (loanAccount != null) {
					loan.startLoan(debt, loanAccount);
				}
				owners.add(owner);
				loans.add(loan);
			} catch (IllegalArgumentException e) {
				// NumberFormatException is an IllegalArgumentException too
				throw new IOException("line " + lineNumber + " of " + fileName + " is not valid: " + e.getMessage(), e);
			}
		}
		for (int i = 0; i < loans.size(); i++) {
			owners.get(i).addLoanRequest(loans.get(i));
		}
	}

	private List<String> readLines() throws IOException {
		if (!isSqlite()) {
			return Files.readAllLines(new File(fileName).toPath(), StandardCharsets.UTF_8);
		}
		List<String> lines = new ArrayList<>();
		try (Connection connection = SqliteDatabase.open(fileName);
				Statement statement = connection.createStatement();
				ResultSet rows = statement.executeQuery("SELECT payload FROM loans ORDER BY loan_id")) {
			while (rows.next()) {
				lines.add(rows.getString("payload"));
			}
		} catch (SQLException e) {
			throw new IOException("Failed to load loans from " + fileName, e);
		}
		return lines;
	}
}
