package com.insurance.dtos;

import java.util.List;

public record PolicyDto(String id, String name, String type, Double coverage, Double premium, String duration,
		Integer durationValue, String durationUnit, Integer paymentIntervalMonths, String paymentFrequencyLabel,
		Double installmentAmount, String description, List<String> benefits,
		List<DocumentTypeDto> requiredPurchaseDocuments, List<DocumentTypeDto> requiredClaimDocuments,
		String purchaseDocumentReferenceId, boolean active) {
}
