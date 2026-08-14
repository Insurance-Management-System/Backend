package com.insurance.entities;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "claims")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Claim {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name="claim_id")
    private Long claimId;

    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="customer_policy_id")
    private CustomerPolicy customerPolicy;

    @Column(name = "claim_number",nullable = false, unique = true, length = 50)
    private String claimNumber;

    @Column(name = "claim_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal claimAmount;

    @Column(name = "claim_reason",columnDefinition = "TEXT")
    private String claimReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status",nullable = false)
    private ClaimStatus status;

    @Column(name="submitted_date",nullable = false)
    private LocalDateTime submittedDate;
    
    @Column(name="approved_date")
    private LocalDateTime approvedDate;

    @Column(name="rejected_date")
    private LocalDateTime rejectedDate;

    @Column(name="admin_comments",columnDefinition = "TEXT")
    private String adminComments;

    @CreationTimestamp
    @Column(name="created_at",nullable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name="updated_at",nullable = false)
    private LocalDateTime updatedAt;
}