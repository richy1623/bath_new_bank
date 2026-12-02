package newbank.server;

import java.util.ArrayList;
import java.util.List;

public class PasswordSecurity {

    public static List<String> validate(String password) {
        List<String> errors = new ArrayList<>();

        // Check if the password is empty.
        if (password == null || password.isEmpty()) {
            return errors;
        }

        // Check if the password length is at least 8 characters.
        if (password.length() < 8) {
            errors.add("Password must be at least 8 characters long.");
        }

        // Password should contain both upper and lower letter, and at least one digit.
        boolean hasUpper = false;
        boolean hasLower = false;
        boolean hasDigit = false;

        for (char c : password.toCharArray()) {
            if (Character.isUpperCase(c)) {
                hasUpper = true;
            } else if (Character.isLowerCase(c)) {
                hasLower = true;
            } else if (Character.isDigit(c)) {
                hasDigit = true;
            }
        }

        if (!hasUpper) {
            errors.add("Password must contain at least one uppercase letter.");
        }
        if (!hasLower) {
            errors.add("Password must contain at least one lowercase letter.");
        }
        if (!hasDigit) {
            errors.add("Password must contain at least one digit.");
        }

        // Check if the password has more than three consecutive repeated characters.
        if (hasConsecutiveRepeatedCharacters(password, 3)) {
            errors.add("Password must not contain 3 or more consecutive repeated characters (e.g., 'aaa' or '111').");
        }
        return errors;
    }

    private static boolean hasConsecutiveRepeatedCharacters(String password, int threshold) {
        int count = 1;
        for (int i = 1; i < password.length(); i++) {
            if (password.charAt(i) == password.charAt(i - 1)) {
                count++;
                if (count >= threshold) {
                    return true;
                }
            } else {
                count = 1;
            }
        }
        return false;
    }
}
