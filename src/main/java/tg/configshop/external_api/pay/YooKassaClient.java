package tg.configshop.external_api.pay;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

public class YooKassaClient {
    public static final String CURRENCY = "RUB";
    private final RestClient client;
    private final boolean configured;

    public YooKassaClient(RestClient client, boolean configured) {
        this.client = client;
        this.configured = configured;
    }

    public Payment create(UUID requestId, BigDecimal amount, String method, String returnUrl) {
        requireCredentials();
        return client.post().uri("/payments")
                .header("Idempotence-Key", requestId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreatePayment(new Amount(amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString(), CURRENCY),
                        true, "Пополнение баланса", new Metadata(requestId), new Method(method),
                        new Redirect("redirect", returnUrl)))
                .retrieve().body(Payment.class);
    }

    public Payment payment(String id) {
        requireCredentials();
        return client.get().uri("/payments/{id}", id).retrieve().body(Payment.class);
    }

    public Refund refund(String id) {
        requireCredentials();
        return client.get().uri("/refunds/{id}", id).retrieve().body(Refund.class);
    }

    private void requireCredentials() {
        if (!configured) throw new RestClientException("YooKassa credentials are unavailable");
    }

    private record CreatePayment(Amount amount, boolean capture, String description, Metadata metadata,
                                 @JsonProperty("payment_method_data") Method method, Redirect confirmation) {}
    private record Redirect(String type, @JsonProperty("return_url") String returnUrl) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payment(String id, String status, Amount amount, Metadata metadata,
                          @JsonProperty("payment_method") Method method, Confirmation confirmation) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Refund(String id, String status, Amount amount, @JsonProperty("payment_id") String paymentId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Amount(String value, String currency) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Metadata(@JsonProperty("top_up_id") UUID topUpId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Method(String type) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Confirmation(String type, @JsonProperty("confirmation_url") String url) {}
}
