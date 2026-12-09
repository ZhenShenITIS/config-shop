package tg.configshop.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import tg.configshop.constants.PaymentProvider;
import tg.configshop.external_api.pay.constants.PaymentMethod;
import tg.configshop.external_api.pay.constants.PaymentStatus;
import tg.configshop.external_api.pay.converter.PaymentMethodConverter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor
@Table(name = "platega_payments")
public class PaymentAttempt {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "request_id", unique = true)
    private UUID requestId;
    @Column(name = "provider_payment_id")
    private String transactionId;
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private PaymentProvider provider = PaymentProvider.PLATEGA;
    private String returnUrl;
    private Instant firstRequestAt;
    @ManyToOne(optional = false)
    private Account account;
    @Builder.Default
    private Instant createdAt = Instant.now();
    @Builder.Default
    private Instant updatedAt = Instant.now();
    @Convert(converter = PaymentMethodConverter.class)
    private PaymentMethod paymentMethod;
    private String redirect;
    @Column(precision = 20, scale = 2)
    private BigDecimal amount;
    private String currency;
    @Enumerated(EnumType.STRING)
    private PaymentStatus status;

}
