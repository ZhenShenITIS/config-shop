package tg.configshop.external_api.pay.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tg.configshop.constants.PaymentProvider;
import tg.configshop.external_api.pay.YooKassaClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class YooKassaConfig {
    @Bean
    YooKassaClient yooKassaClient(@Value("${payments.new-provider:PLATEGA}") PaymentProvider provider,
                                @Value("${YOOKASSA_SHOP_ID:}") String shopId,
                                @Value("${YOOKASSA_SECRET_KEY:}") String secret) {
        boolean configured = !shopId.isBlank() && !secret.isBlank();
        if ((provider == PaymentProvider.YOOKASSA || !shopId.isBlank() || !secret.isBlank()) && !configured) {
            throw new IllegalArgumentException("Configure both YOOKASSA_SHOP_ID and YOOKASSA_SECRET_KEY");
        }
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(15));
        var builder = RestClient.builder().baseUrl("https://api.yookassa.ru/v3").requestFactory(factory);
        if (configured) builder.defaultHeaders(headers -> headers.setBasicAuth(shopId, secret));
        return new YooKassaClient(builder.build(), configured);
    }
}
