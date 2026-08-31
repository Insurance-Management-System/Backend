package com.insurance.util;

import java.util.Arrays;
import java.util.stream.Collectors;

import com.insurance.custom_exception.InvalidRequestException;

public final class IdFormat {

	private IdFormat() {
	}

	public static Long parseNumericId(String id) {
		if (id == null) {
			throw new InvalidRequestException("Id is required");
		}
		return Long.valueOf(id.replaceAll("\\D", ""));
	}

	public static String title(String value) {
		return Arrays.stream(value.toLowerCase().split("_"))
				.map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1))
				.collect(Collectors.joining(" "));
	}

	public static String purchaseReferenceId(Long customerUserId, Long policyId) {
		return customerUserId + ":p" + policyId;
	}

	public static String claimReferenceId(Long claimId) {
		return "claim:" + claimId;
	}
}
