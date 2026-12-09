
package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

class PasswordSecurityTest {

	// Valid password
	@Test
	void validPasswordIsAccepted() {
		List<String> errors = PasswordSecurity.validate("Secret123");
		assertTrue(errors.isEmpty());
	}

	// Empty and null passwords
	@Test
	void emptyPasswordIsRejected() {
		List<String> errors = PasswordSecurity.validate("");
		assertEquals(List.of("Password cannot be empty."), errors);
	}

	@Test
	void nullPasswordIsRejected() {
		List<String> errors = PasswordSecurity.validate(null);
		assertEquals(List.of("Password cannot be empty."), errors);
	}

	// Password length
	@Test
	void passwordShorterThanEightCharactersIsRejected() {
		List<String> errors = PasswordSecurity.validate("Abc1234");
		assertEquals(List.of("Password must be at least 8 characters long."), errors);
	}

	@Test
	void passwordWithExactlyEightCharactersIsAccepted() {
		List<String> errors = PasswordSecurity.validate("Abc12345");
		assertTrue(errors.isEmpty());
	}

	// Uppercase, lowercase and digit requirements
	@Test
	void passwordWithoutUppercaseIsRejected() {
		List<String> errors = PasswordSecurity.validate("secret12");
		assertEquals(List.of("Password must contain at least one uppercase letter."), errors);
	}

	@Test
	void passwordWithoutLowercaseIsRejected() {
		List<String> errors = PasswordSecurity.validate("SECRET12");
		assertEquals(List.of("Password must contain at least one lowercase letter."), errors);
	}

	@Test
	void passwordWithoutDigitIsRejected() {
		List<String> errors = PasswordSecurity.validate("SecretAb");
		assertEquals(List.of("Password must contain at least one digit."), errors);
	}

	// Consecutive repeated characters
	@Test
	void twoConsecutiveRepeatedCharactersAreAccepted() {
		List<String> errors = PasswordSecurity.validate("PassWord12");
		assertTrue(errors.isEmpty());
	}

	@Test
	void threeConsecutiveRepeatedLettersAreRejected() {
		List<String> errors = PasswordSecurity.validate("PasssWord12");
		assertEquals(
				List.of("Password must not contain 3 or more consecutive repeated characters (e.g., 'aaa' or '111')."),
				errors);
	}

	@Test
	void threeConsecutiveRepeatedDigitsAreRejected() {
		List<String> errors = PasswordSecurity.validate("Secret111");
		assertEquals(
				List.of("Password must not contain 3 or more consecutive repeated characters (e.g., 'aaa' or '111')."),
				errors);
	}

	@Test
	void fourConsecutiveRepeatedCharactersAreRejected() {
		List<String> errors = PasswordSecurity.validate("Secretttt12");
		assertEquals(
				List.of("Password must not contain 3 or more consecutive repeated characters (e.g., 'aaa' or '111')."),
				errors);
	}

	@Test
	void nonConsecutiveRepeatedCharactersAreAccepted() {
		List<String> errors = PasswordSecurity.validate("Ab1b2b3C");
		assertTrue(errors.isEmpty());
	}

	// Password containing spaces
	@Test
	void passwordContainingSpacesIsAccepted() {
		List<String> errors = PasswordSecurity.validate("My Secret12");
		assertTrue(errors.isEmpty());
	}

	// Multiple validation failures
	@Test
	void passwordViolatingMultipleRulesReturnsAllErrors() {
		List<String> errors = PasswordSecurity.validate("aaa");

		assertEquals(4, errors.size());

		assertTrue(errors.contains("Password must be at least 8 characters long."));

		assertTrue(errors.contains("Password must contain at least one uppercase letter."));

		assertTrue(errors.contains("Password must contain at least one digit."));

		assertTrue(errors.contains(
				"Password must not contain 3 or more consecutive repeated characters (e.g., 'aaa' or '111')."));
	}
}