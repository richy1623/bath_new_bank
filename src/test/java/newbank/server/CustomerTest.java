package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class CustomerTest {

	@Test
	void newCustomerHasDetailsAndNoAccounts() {
		Customer c = new Customer(7, "Alice Smith", "Secret12", "alice");
		assertEquals(7, c.getId());
		assertEquals("Alice Smith", c.getFullName());
		assertTrue(c.getAccounts().isEmpty());
	}

	@Test
	void correctPasswordMatches() {
		Customer c = new Customer(1, "Alice Smith", "My Secret1", "alice");
		assertTrue(c.checkPassword("My Secret1"));
	}

	@Test
	void wrongPasswordDoesNotMatch() {
		Customer c = new Customer(1, "Alice Smith", "secret12", "alice");
		assertFalse(c.checkPassword("Secret12"));
		assertFalse(c.checkPassword(""));
		assertFalse(c.checkPassword(null));
	}

	@Test
	void passwordWithIncorrectDigitsDoesNotMatch() {
    	Customer c = new Customer(1, "Alice Smith", "Secret12", "alice");
    	assertFalse(c.checkPassword("Secret13"));
	}

	@Test
	void customerWithoutPasswordOnlyMatchesBlank() {
		// test customers have no password (null in addTestData, "" once loaded from the
		// file)
		assertTrue(new Customer(1, "", "", "alice").checkPassword(""));
		assertTrue(new Customer(1, "", "", "alice").checkPassword(""));
		assertFalse(new Customer(1, "", "", "alice").checkPassword("anything"));
	}
}
