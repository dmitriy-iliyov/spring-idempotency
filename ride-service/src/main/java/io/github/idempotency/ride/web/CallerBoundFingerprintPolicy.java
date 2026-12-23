package io.github.idempotency.ride.web;

import io.github.dmitriyiliyov.idempify.core.fingerprint.FingerprintMismatchContext;
import io.github.dmitriyiliyov.idempify.core.fingerprint.FingerprintPolicy;
import io.github.dmitriyiliyov.idempify.core.request.RequestContext;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

public final class CallerBoundFingerprintPolicy implements FingerprintPolicy {

    private static final String AUTHORIZATION_HEADER = "Authorization";

    private final FingerprintPolicy delegate;

    public CallerBoundFingerprintPolicy(FingerprintPolicy delegate) {
        this.delegate = Objects.requireNonNull(delegate);
    }

    @Override
    public String generate(RequestContext request) {
        String authorization = request.getHeader(AUTHORIZATION_HEADER);

        if (authorization == null) {
            throw new IllegalStateException("Authorization header is required");
        }

        String bodyFingerprint = delegate.generate(request);

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(authorization.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(bodyFingerprint.getBytes(StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    @Override
    public boolean match(String first, String second) {
        return delegate.match(first, second);
    }

    @Override
    public void handle(FingerprintMismatchContext context) {
        delegate.handle(context);
    }
}
