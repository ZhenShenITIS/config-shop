package tg.configshop.external_api.pay;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class YooKassaClientTest {
    private static final String BASE_URL = "https://api.yookassa.ru/v3";
    private static final String AUTH = "Basic c2hvcDpzZWNyZXQ=";
    private static final UUID REQUEST_ID = UUID.fromString("077b8d38-0944-43c5-a719-94b941abcba1");
    private static final String PAYMENT_ID = "22e12f66-000f-5000-8000-18db351245c7";
    private static final String REFUND_ID = "22e12f66-000f-5000-8000-18db351245c8";

    private final RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL)
            .defaultHeaders(headers -> headers.setBasicAuth("shop", "secret"));
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final YooKassaClient client = new YooKassaClient(builder.build(), true);

    @Test void createsSingleStageHostedPaymentWithExactBodyAndIdempotenceKey() {
        var url = "https://example.invalid/dashboard?topUp=" + REQUEST_ID;
        server.expect(requestTo(BASE_URL + "/payments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, AUTH))
                .andExpect(header("Idempotence-Key", REQUEST_ID.toString()))
                .andExpect(content().json("""
                        {"amount":{"value":"100.00","currency":"RUB"},"capture":true,"description":"Пополнение баланса",
                         "metadata":{"top_up_id":"%s"},"payment_method_data":{"type":"sbp"},
                         "confirmation":{"type":"redirect","return_url":"%s"}}
                        """.formatted(REQUEST_ID, url), JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {"id":"%s","status":"pending","amount":{"value":"100.00","currency":"RUB"},
                         "metadata":{"top_up_id":"%s"},"payment_method":{"type":"sbp"},
                         "confirmation":{"type":"redirect","confirmation_url":"https://example.invalid/pay"},
                         "test":true}
                        """.formatted(PAYMENT_ID, REQUEST_ID), MediaType.APPLICATION_JSON));
        var result = client.create(REQUEST_ID, BigDecimal.valueOf(100), "sbp", url);
        assertEquals(REQUEST_ID, result.metadata().topUpId());
        assertEquals(PAYMENT_ID, result.id());
        assertEquals("https://example.invalid/pay", result.confirmation().url());
        server.verify();
    }

    @Test void getsPaymentAndRefundUsingBasicAuthAndEmptyBody() {
        server.expect(requestTo(BASE_URL + "/payments/" + PAYMENT_ID))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, AUTH))
                .andExpect(content().string(""))
                .andRespond(withSuccess("""
                        {"id":"%s","status":"succeeded","amount":{"value":"100.00","currency":"RUB"},
                         "metadata":{"top_up_id":"%s"},"payment_method":{"type":"sberbank"}}
                        """.formatted(PAYMENT_ID, REQUEST_ID), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/refunds/" + REFUND_ID))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, AUTH))
                .andExpect(content().string(""))
                .andRespond(withSuccess("""
                        {"id":"%s","payment_id":"%s","status":"succeeded","amount":{"value":"10.25","currency":"RUB"}}
                        """.formatted(REFUND_ID, PAYMENT_ID), MediaType.APPLICATION_JSON));
        assertEquals("sberbank", client.payment(PAYMENT_ID).method().type());
        var refund = client.refund(REFUND_ID);
        assertEquals(PAYMENT_ID, refund.paymentId());
        assertEquals("10.25", refund.amount().value());
        server.verify();
    }
}
