package io.github.idempotency.ride.web;

import io.github.dmitriyiliyov.idempify.core.fingerprint.FingerprintMismatchContext;
import io.github.dmitriyiliyov.idempify.core.fingerprint.FingerprintPolicy;
import io.github.dmitriyiliyov.idempify.core.request.RequestContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CallerBoundFingerprintPolicyUnitTest {

    @Mock
    private FingerprintPolicy delegate;

    @Mock
    private RequestContext request;

    @Mock
    private FingerprintMismatchContext mismatchContext;

    private CallerBoundFingerprintPolicy tested;

    @BeforeEach
    void setUp() {
        tested = new CallerBoundFingerprintPolicy(delegate);
    }

    @Test
    @DisplayName("UT generate() when the same rider retries should produce the same fingerprint")
    void generate_whenSameRiderRetries_shouldProduceSameFingerprint() {
        // given
        when(request.getHeader("Authorization")).thenReturn("rider-one");
        when(delegate.generate(request)).thenReturn("body-fingerprint");

        // when
        String first = tested.generate(request);
        String second = tested.generate(request);

        // then
        assertThat(first).isEqualTo(second);
    }

    @Test
    @DisplayName("UT generate() when different riders send the same body should produce different fingerprints")
    void generate_whenDifferentRidersSendSameBody_shouldProduceDifferentFingerprints() {
        // given
        RequestContext firstRequest = org.mockito.Mockito.mock(RequestContext.class);
        RequestContext secondRequest = org.mockito.Mockito.mock(RequestContext.class);

        when(firstRequest.getHeader("Authorization")).thenReturn("rider-one");
        when(secondRequest.getHeader("Authorization")).thenReturn("rider-two");
        when(delegate.generate(firstRequest)).thenReturn("same-body-fingerprint");
        when(delegate.generate(secondRequest)).thenReturn("same-body-fingerprint");

        // when
        String first = tested.generate(firstRequest);
        String second = tested.generate(secondRequest);

        // then
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    @DisplayName("UT generate() should preserve the delegate body fingerprint")
    void generate_shouldUseDelegateBodyFingerprint() {
        // given
        when(request.getHeader("Authorization")).thenReturn("rider-one");
        when(delegate.generate(request)).thenReturn("body-fingerprint");

        // when
        tested.generate(request);

        // then
        verify(delegate).generate(request);
    }

    @Test
    @DisplayName("UT match() should delegate to the wrapped policy")
    void match_shouldDelegateToWrappedPolicy() {
        // given
        when(delegate.match("first", "second")).thenReturn(false);

        // when
        boolean result = tested.match("first", "second");

        // then
        assertThat(result).isFalse();
        verify(delegate).match("first", "second");
    }

    @Test
    @DisplayName("UT handle() should delegate to the wrapped policy")
    void handle_shouldDelegateToWrappedPolicy() {
        // when
        tested.handle(mismatchContext);

        // then
        verify(delegate).handle(mismatchContext);
    }
}
