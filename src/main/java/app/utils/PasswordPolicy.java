package app.utils;

import app.exceptions.ValidationException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;

public class PasswordPolicy
{
    private static final int MIN_LENGTH = 12;
    private static final Set<String> BLOCKED_PASSWORDS = loadBlockedPasswords();

    private PasswordPolicy() {}

    public static void validate(String password)
    {
        if (password == null || password.length() < MIN_LENGTH)
        {
            throw new ValidationException("Password must be at least " + MIN_LENGTH + " characters");
        }

        if (BLOCKED_PASSWORDS.contains(password.trim().toLowerCase()))
        {
            throw new ValidationException("This password is too common. Choose another one");
        }
    }

    private static Set<String> loadBlockedPasswords()
    {
        try (InputStream file = PasswordPolicy.class.getResourceAsStream("/blocked-passwords.txt"))
        {
            if (file == null)
            {
                throw new IllegalStateException("blocked-passwords.txt was not found");
            }

            return new String(file.readAllBytes(), StandardCharsets.UTF_8)
                .lines()
                .map(line -> line.trim().toLowerCase())
                .filter(line -> !line.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }
}
