package com.insurance.entities;

import java.time.LocalDateTime;

import org.hibernate.annotations.CreationTimestamp;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Entity
@Table(name = "policy_document_requirements",
		uniqueConstraints = @UniqueConstraint(columnNames = { "policy_id", "document_type_id" }))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PolicyDocumentRequirement {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "requirement_id")
	private Long requirementId;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "policy_id", nullable = false)
	@ToString.Exclude
	@JsonIgnore
	private Policy policy;

	@ManyToOne(fetch = FetchType.EAGER)
	@JoinColumn(name = "document_type_id", nullable = false)
	private DocumentType documentType;

	@CreationTimestamp
	@Column(name = "created_at")
	private LocalDateTime createdAt;
}
