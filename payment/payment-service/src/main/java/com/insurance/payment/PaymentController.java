package com.insurance.payment;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {
	private final PaymentTransactionRepository payments;
	private final String keyId;
	private final String keySecret;
	private final RestClient razorpayClient;

	public PaymentController(PaymentTransactionRepository payments,
			@Value("${razorpay.key-id}") String keyId,
			@Value("${razorpay.key-secret}") String keySecret) {
		this.payments = payments;
		this.keyId = keyId;
		this.keySecret = keySecret;
		this.razorpayClient = RestClient.builder()
				.baseUrl("https://api.razorpay.com/v1")
				.defaultHeader("Authorization", "Basic " + Base64.getEncoder()
						.encodeToString((keyId + ":" + keySecret).getBytes(StandardCharsets.UTF_8)))
				.build();
	}

	@PostMapping("/orders")
	@Transactional
	public PaymentResponse createOrder(@Valid @RequestBody CreatePaymentRequest request) {
		PaymentTransaction payment = new PaymentTransaction();
		payment.setPaymentNumber("PAY-" + System.currentTimeMillis());
		payment.setCustomerId(request.customerId());
		payment.setCustomerPolicyId(request.customerPolicyId());
		payment.setAmount(request.amount());
		payment.setStatus(PaymentStatus.PENDING);
		Map<?, ?> order = razorpayClient.post()
				.uri("/orders")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of(
						"amount", request.amount().multiply(BigDecimal.valueOf(100)).intValueExact(),
						"currency", "INR",
						"receipt", payment.getPaymentNumber(),
						"notes", Map.of(
								"customerId", String.valueOf(request.customerId()),
								"customerPolicyId", String.valueOf(request.customerPolicyId()))))
				.retrieve()
				.body(Map.class);
		payment.setRazorpayOrderId(String.valueOf(order.get("id")));
		return toResponse(payments.save(payment));
	}

	@PatchMapping("/{paymentNumber}/success")
	@Transactional
	public PaymentResponse success(@PathVariable String paymentNumber, @Valid @RequestBody PaymentSuccessRequest request) {
		PaymentTransaction payment = find(paymentNumber);
		// Fail closed: an unconfigured secret must never be treated as "signature accepted".
		if (keySecret.isBlank() || !signatureValid(request.razorpayOrderId(), request.razorpayPaymentId(), request.signature())) {
			payment.setStatus(PaymentStatus.FAILED);
			payment.setFailureReason("Invalid Razorpay signature");
			return toResponse(payment);
		}
		payment.setStatus(PaymentStatus.SUCCESS);
		payment.setRazorpayOrderId(request.razorpayOrderId());
		payment.setRazorpayPaymentId(request.razorpayPaymentId());
		return toResponse(payment);
	}

	@PatchMapping("/{paymentNumber}/failure")
	@Transactional
	public PaymentResponse failure(@PathVariable String paymentNumber, @RequestBody PaymentFailureRequest request) {
		PaymentTransaction payment = find(paymentNumber);
		payment.setStatus(PaymentStatus.FAILED);
		payment.setFailureReason(request.reason());
		return toResponse(payment);
	}

	@GetMapping("/customer/{customerId}")
	public List<PaymentResponse> byCustomer(@PathVariable Long customerId) {
		return payments.findByCustomerIdOrderByCreatedAtDesc(customerId).stream().map(this::toResponse).toList();
	}

	@GetMapping("/customer/{customerId}/pending")
	public PendingPaymentResponse pending(@PathVariable Long customerId) {
		return new PendingPaymentResponse(payments.existsByCustomerIdAndStatus(customerId, PaymentStatus.PENDING));
	}

	private PaymentTransaction find(String paymentNumber) {
		return payments.findByPaymentNumber(paymentNumber)
				.orElseThrow(() -> new IllegalArgumentException("Payment not found: " + paymentNumber));
	}

	private boolean signatureValid(String orderId, String paymentId, String signature) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(keySecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			String expected = HexFormat.of().formatHex(mac.doFinal((orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8)));
			return expected.equals(signature);
		} catch (InvalidKeyException | NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Could not verify Razorpay signature", ex);
		}
	}

	private PaymentResponse toResponse(PaymentTransaction payment) {
		return new PaymentResponse(payment.getPaymentNumber(), payment.getCustomerId(), payment.getCustomerPolicyId(),
				payment.getAmount(), payment.getCurrency(), payment.getStatus().name(), keyId, payment.getRazorpayOrderId(),
				payment.getRazorpayPaymentId(), payment.getFailureReason());
	}

	public record CreatePaymentRequest(@NotNull Long customerId, @NotNull Long customerPolicyId,
			@NotNull @Positive BigDecimal amount) {
	}

	public record PaymentSuccessRequest(@NotBlank String razorpayOrderId, @NotBlank String razorpayPaymentId,
			@NotBlank String signature) {
	}

	public record PaymentFailureRequest(String reason) {
	}

	public record PendingPaymentResponse(boolean pending) {
	}

	public record PaymentResponse(String paymentNumber, Long customerId, Long customerPolicyId, BigDecimal amount,
			String currency, String status, String razorpayKeyId, String razorpayOrderId, String razorpayPaymentId,
			String failureReason) {
	}
}
