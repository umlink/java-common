package com.example.platform.user.service;

import com.example.platform.user.config.H5AuthSettings;
import com.example.platform.user.domain.H5User;
import com.example.platform.user.domain.UserAuthError;
import com.example.platform.user.domain.UserAuthFailure;
import com.example.platform.user.mapper.H5UserMapper;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@Profile(H5AuthSettings.PROFILE)
public class H5UserService {
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9._-]{2,63}");
    private static final int MIN_PASSWORD_CHARS = 12;
    private static final int BCRYPT_MAX_BYTES = 72;

    private final H5UserMapper mapper;
    private final BCryptPasswordEncoder encoder;
    private final String dummyHash;

    public H5UserService(H5UserMapper mapper, BCryptPasswordEncoder encoder) {
        this.mapper = mapper;
        this.encoder = encoder;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    public UserSummary create(String input, String password) {
        String username = normalize(input);
        if (username == null || !passwordFits(password)
                || password.codePointCount(0, password.length()) < MIN_PASSWORD_CHARS || password.isBlank()) {
            throw new UserAuthFailure(UserAuthError.INVALID_INPUT);
        }
        var user = new H5User(UUID.randomUUID().toString(), username, encoder.encode(password), true);
        try {
            mapper.insert(user);
        } catch (DuplicateKeyException ex) {
            throw new UserAuthFailure(UserAuthError.USER_EXISTS);
        }
        return new UserSummary(user.id(), user.username());
    }

    H5User authenticate(String input, String password) {
        String username = normalize(input);
        if (!passwordFits(password)) {
            throw new UserAuthFailure(UserAuthError.INVALID_CREDENTIALS);
        }
        H5User user = username == null ? null : mapper.byUsername(username);
        boolean match = encoder.matches(password, user == null ? dummyHash : user.passwordHash());
        if (!match || user == null || !user.enabled()) {
            throw new UserAuthFailure(UserAuthError.INVALID_CREDENTIALS);
        }
        return user;
    }

    H5User enabled(String id) {
        H5User user = mapper.byId(id);
        if (user == null || !user.enabled()) {
            throw new UserAuthFailure(UserAuthError.SESSION_EXPIRED);
        }
        return user;
    }

    static String normalize(String user) {
        if (user == null || user.length() > 128) return null;
        String normalized = user.strip().toLowerCase(Locale.ROOT);
        return USERNAME.matcher(normalized).matches() ? normalized : null;
    }

    private static boolean passwordFits(String password) {
        return password != null && password.length() <= BCRYPT_MAX_BYTES
                && password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES;
    }

    public record UserSummary(String id, String username) {}
}
