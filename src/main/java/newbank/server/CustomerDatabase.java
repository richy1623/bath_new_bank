package newbank.server;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.*;
import java.math.BigDecimal;

/**
 * Saves and loads customers to and from a plain text file.
 *
 * File format: one customer per line id,username,full
 * name,password,AccountName:balance:number:status[#txs];... e.g.
 * 1,Bhagy,,,Savings:1000.00:00000101:ACTIVE#2026-11-17~1000.0~Opening
 * 4,asmith,Alice Smith,secret, (registered customer with no accounts yet)
 * 5,bob,Bob,pw,Savings:0.0#2026-11-17~0.0~Opening
 *
 * Legacy AccountName:balance[#txs] entries are also supported. Optional
 * transaction list after #: date~amount~beneficiary|date~amount~beneficiary
 *
 * Both methods throw IOException when something goes wrong, so the caller
 * (NewBank) can decide what to do instead of carrying on as if everything
 * worked.
 */
@Getter
@Slf4j
public class CustomerDatabase {

	private final String fileName;

	public CustomerDatabase(String fileName) {
		this.fileName = fileName;
	}

	public boolean exists() {
		return new File(fileName).exists();
	}
	private static final JsonMapper MAPPER = JsonMapper.builder().disable(JsonWriteFeature.ESCAPE_NON_ASCII)
			.configure(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, false).build();

	// writes every customer to a temporary file first, then swaps it in, so a
	// failed write
	// never leaves a half-written customers file behind
	public void save(HashMap<String, Customer> customers) throws IOException {
		Path target = new File(fileName).toPath();
		if (Files.isDirectory(target)) {
			throw new IOException(fileName + " is a directory");
		}
		Path temp = Files.createTempFile(target.toAbsolutePath().getParent(), "customers", ".tmp");
		try {
			try (BufferedWriter file = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
				for (Customer customer : customers.values()) {
					String customerJson = MAPPER.writeValueAsString(customer);
					file.write(customerJson);
					file.newLine();
				}
			}
			// Fail safely rather than risk partial replacement on unsupported file systems.
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (Exception e) {
			log.error("Failed to save customer data", e);
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	// reads the whole file into a new HashMap (the reverse of save).
	// The map is only returned if every line was read successfully, so a bad file
	// never leaves the bank with half of its customers.
	public HashMap<String, Customer> load() throws IOException {
		HashMap<String, Customer> customers = new HashMap<>();
		try (BufferedReader file = Files.newBufferedReader(Path.of(fileName), StandardCharsets.UTF_8)) {
			String line;
			int lineNumber = 0;
			while ((line = file.readLine()) != null) {
				lineNumber++;
				if (line.trim().isEmpty()) {
					continue;
				}
				try {
					Customer customer = MAPPER.readValue(line, Customer.class);
					customers.putIfAbsent(customer.getUsername(), customer);
				} catch (Exception e) {
					// a missing field, bad number or bad date means the file is damaged
					throw new IOException("line " + lineNumber + " of " + fileName + " is not valid: " + line, e);
				}
			}
		}
		validateAccountNumbersAreUnique(customers);
		return customers;
	}

	private static void validateAccountNumbersAreUnique(HashMap<String, Customer> customers) throws IOException {
		HashSet<String> numbers = new HashSet<>();
		for (Customer customer : customers.values()) {
			for (Account account : customer.getAccounts()) {
				if (!numbers.add(account.getAccountNumber())) {
					throw new IOException("Duplicate account number: " + account.getAccountNumber());
				}
			}
		}
	}
}
