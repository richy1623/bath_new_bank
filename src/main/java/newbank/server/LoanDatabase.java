package newbank.server;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import newbank.server.loans.models.LoanRequest;

/**
 * Saves and loads loan applications to and from a plain text file
 * (loans_database.txt, next to customers_database.txt).
 *
 * File format: one loan per line
 * id,username,amount,currentDebt,interestRate,termMonths,accountNumber,status
 * e.g. 1,alice,500.00,500.00,0.05,12,00000101,PENDING
 *
 * The status is PENDING, APPROVED or REJECTED. An approved loan is active until
 * its debt is paid off. Loan payments are not saved yet, because the server has
 * no command to make one.
 *
 * Like CustomerDatabase, both methods throw IOException when something goes
 * wrong, and saving writes a temporary file first and then swaps it in.
 */
public class LoanDatabase {

	private final String fileName;

	public LoanDatabase(String fileName) {
		this.fileName = fileName;
	}

	public boolean exists() {
		return new File(fileName).exists();
	}

	// Pending, Approved or Rejected, as customers see it (saved in capitals)
	public static String status(LoanRequest loan) {
		if (loan.isPending()) {
			return "Pending";
		}
		return loan.isApproved() ? "Approved" : "Rejected";
	}

	// loanCustomers: each username and the loan code's Customer that holds their
	// loans
	public void save(Map<String, newbank.server.loans.models.Customer> loanCustomers) throws IOException {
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
								+ status(loan).toUpperCase());
						file.newLine();
					}
				}
			}
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	// customerFor gives the loan code's Customer for a username, or null if there
	// is no such customer. Every line is read before any loan is added, so a
	// damaged file adds nothing.
	public void load(Function<String, newbank.server.loans.models.Customer> customerFor) throws IOException {
		List<newbank.server.loans.models.Customer> owners = new ArrayList<>();
		List<LoanRequest> loans = new ArrayList<>();
		HashSet<Long> ids = new HashSet<>();
		try (BufferedReader file = Files.newBufferedReader(new File(fileName).toPath(), StandardCharsets.UTF_8)) {
			String line;
			int lineNumber = 0;
			while ((line = file.readLine()) != null) {
				lineNumber++;
				if (line.trim().isEmpty()) {
					continue;
				}
				try {
					String[] fields = line.split(",", -1);
					if (fields.length != 8) {
						throw new IllegalArgumentException("it should have 8 fields");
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
					boolean approved = fields[7].equals("APPROVED");
					if (!pending && !approved && !fields[7].equals("REJECTED")) {
						throw new IllegalArgumentException("unknown status " + fields[7]);
					}
					boolean active = approved && debt.signum() > 0;
					LoanRequest loan = new LoanRequest(id, owner, amount, debt, rate, active, approved, pending,
							new ArrayList<>());
					loan.setApplicationDetails(term, fields[6]);
					owners.add(owner);
					loans.add(loan);
				} catch (IllegalArgumentException e) {
					// NumberFormatException is an IllegalArgumentException too
					throw new IOException("line " + lineNumber + " of " + fileName + " is not valid: " + e.getMessage(),
							e);
				}
			}
		}
		for (int i = 0; i < loans.size(); i++) {
			owners.get(i).addLoanRequest(loans.get(i));
		}
	}
}
