package com.insurance.auth.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "insurance-service", url = "${ims.service.url}")
public interface InsuranceServiceClient {
	@PostMapping("/customers")
	void createCustomer(@RequestHeader("X-Service-Token") String token, @RequestBody CustomerSyncRequest request);

	@DeleteMapping("/customers/{userId}")
	void deleteCustomer(@RequestHeader("X-Service-Token") String token, @PathVariable Long userId);

	record CustomerSyncRequest(Long userId, String firstName, String lastName, String email, String phone) {
	}
}
