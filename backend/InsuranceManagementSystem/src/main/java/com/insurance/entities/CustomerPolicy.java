package com.insurance.entities;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.CascadeType;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Entity
@Table(name = "customer_policies")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CustomerPolicy {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name="customer_policy_id")
    private Long customerPolicyId;

    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="customer_id")
    private Customer customer;

    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="policy_id")
    private Policy policy;
    
    @OneToMany(
            mappedBy="customerPolicy",
            cascade=CascadeType.ALL
    )
    @ToString.Exclude
    @JsonIgnore
    private List<Claim> claims=new ArrayList<>();

    @Column(name="policy_number",nullable = false, unique = true, length = 50)
    private String policyNumber;

    @Column(name="start_date",nullable = false)
    private LocalDate startDate;

    @Column(name="end_date",nullable = false)
    private LocalDate endDate;

    @Column(name="premium_amount",nullable = false, precision = 15, scale = 2)
    private BigDecimal premiumAmount;

    @Column(name="coverage_amount",nullable = false, precision = 15, scale = 2)
    private BigDecimal coverageAmount;

    @Column(name = "installment_amount", precision = 15, scale = 2)
    private BigDecimal installmentAmount;

    @Column(name = "total_installments")
    private Integer totalInstallments;

    @Column(name = "paid_installments")
    private Integer paidInstallments = 0;

    @Column(name = "missed_installments")
    private Integer missedInstallments = 0;

    @Column(name = "next_due_date")
    private LocalDate nextDueDate;

    @Column(name = "expiring_soon_notified", nullable = false)
    private boolean expiringSoonNotified = false;

    @Enumerated(EnumType.STRING)
    @Column(name="status",nullable = false)
    private CustomerPolicyStatus status;

    @CreationTimestamp
    @Column(name="created_at",nullable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name="updated_at",nullable = false)
    private LocalDateTime updatedAt;
}