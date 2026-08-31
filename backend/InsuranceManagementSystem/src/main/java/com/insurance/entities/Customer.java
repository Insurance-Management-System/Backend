package com.insurance.entities;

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
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Positive;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import lombok.Setter;
import lombok.ToString;

 

@Table(name = "customers")
@Getter
@Setter
@ToString
@Entity
@NoArgsConstructor
@AllArgsConstructor
public class Customer {
	
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "customer_id")
	private Long customerId;
	
	private Long userId;

	@Column(length = 100, nullable = false)
	private String name;

	@Column(length = 100, nullable = false)
	private String email;

	@Column(length = 20, nullable = false)
	private String phone;
	
	@OneToMany(
		    mappedBy="customer",
		    cascade=CascadeType.ALL,
		    orphanRemoval=true
		)
	@JsonIgnore
	@ToString.Exclude
	private List<CustomerPolicy> customerPolicies=new ArrayList<>();
	
	private LocalDate dob;
	
	@Enumerated(EnumType.STRING)
	private Gender gender;
	
	@Column
	private String address;
	
	@Column(length = 100)
	private String city;
	
	@Column(length = 100)
	private String state;
	
	@Column(length = 10)
	private String pincode;
	
	@Column(length = 20, unique = true)
	private String aadhaar;
	
	@Column(length = 20 , unique = true)
	private String pan;
	
	@Column(length = 100)
	private String occupation;
	
	@Column(name = "annual_income")
	@Positive
	private Double annualIncome;

	@Enumerated(EnumType.STRING)
	@Column(name = "kyc_status", nullable = false, length = 30)
	private KycStatus kycStatus = KycStatus.NOT_STARTED;
	
	@CreationTimestamp
	@Column(name = "created_at" , nullable = false)
	private LocalDateTime createdAt;
	
	@UpdateTimestamp
	@Column(name = "updated_at" , nullable = false)
	private LocalDateTime updatedAt;

}
