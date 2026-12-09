package tg.configshop.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Table(name = "yookassa_refunds")
public class YooKassaRefund {
    @Id
    private String providerRefundId;
    @ManyToOne(optional = false)
    private PaymentAttempt paymentAttempt;
    @Column(precision = 20, scale = 2)
    private BigDecimal amount;
    private String currency;
    private Instant recordedAt;
}
