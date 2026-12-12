package com.example.platform.user.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import com.example.platform.user.config.H5AuthSettings;
import com.example.platform.user.config.H5TokenIssuer;
import com.example.platform.user.domain.UserAuthError;
import com.example.platform.user.domain.UserAuthFailure;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
@Profile(H5AuthSettings.PROFILE)
public class H5SessionService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern SESSION_ID = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(1);
    private static final int ATTEMPTS_PER_ADDRESS = 30;
    private static final int ATTEMPTS_PER_ACCOUNT_ADDRESS = 8;
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return n
            """, Long.class);

    private final H5UserService users;
    private final H5TokenIssuer tokens;
    private final StringRedisTemplate redis;
    private final String namespace;

    public H5SessionService(H5UserService users, H5TokenIssuer tokens, StringRedisTemplate redis,
                            H5AuthSettings settings) {
        this.users = users;
        this.tokens = tokens;
        this.redis = redis;
        this.namespace = settings.redisNamespace() + ":h5:auth:";
    }

    public Login start(String username, String password, String address, String previousSession) {
        limit("address", address, ATTEMPTS_PER_ADDRESS);
        String account = H5UserService.normalize(username);
        limit("account-address", digest(account == null ? "" : account, address),
                ATTEMPTS_PER_ACCOUNT_ADDRESS);
        var user = users.authenticate(username, password);
        end(previousSession);
        byte[] nonce = new byte[32];
        RANDOM.nextBytes(nonce);
        String session = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        redis.opsForValue().set(sessionKey(session), user.id(), H5AuthSettings.SESSION_TTL);
        return new Login(session, access(user.id()));
    }

    public Access restore(String session) {
        if (!valid(session)) throw new UserAuthFailure(UserAuthError.SESSION_EXPIRED);
        String id = redis.opsForValue().get(sessionKey(session));
        if (id == null) throw new UserAuthFailure(UserAuthError.SESSION_EXPIRED);
        return access(users.enabled(id).id());
    }

    public void end(String session) {
        if (valid(session)) redis.delete(sessionKey(session));
    }

    private Access access(String id) {
        return new Access(id, tokens.issue(id));
    }

    private void limit(String dimension, String input, int max) {
        String key = namespace + "limit:" + digest(dimension, input);
        Long count = redis.execute(INCREMENT, List.of(key), Long.toString(ATTEMPT_WINDOW.toMillis()));
        if (count == null || count > max) throw new UserAuthFailure(UserAuthError.TOO_MANY_ATTEMPTS);
    }

    private static boolean valid(String session) {
        return session != null && SESSION_ID.matcher(session).matches();
    }

    private String sessionKey(String session) {
        return namespace + "session:" + digest("session", session);
    }

    private static String digest(String purpose, String value) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update(purpose.getBytes(StandardCharsets.UTF_8));
            hash.update((byte) 0);
            return HexFormat.of().formatHex(hash.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Required SHA-256 unavailable", impossible);
        }
    }

    public record Access(String userId, String accessToken) {}
    public record Login(String session, Access access) {}
}
