package com.insurance.entities;

import java.time.LocalDateTime;

import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A notification always belongs to exactly one recipient (recipientUserId + recipientRole).
 * There is no "shared" or "global" row - a broadcast to all customers is fanned out into one row
 * per customer at write time. This is what makes cross-user/cross-role leakage structurally
 * impossible rather than something enforced only by a query filter.
 */
@Entity
@Table(name = "notifications")
@Getter
@Setter
@NoArgsConstructor
public class NotificationRecord {
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "notification_id")
	private Long notificationId;

	@Column(name = "recipient_user_id", nullable = false)
	private Long recipientUserId;

	@Enumerated(EnumType.STRING)
	@Column(name = "recipient_role", nullable = false, length = 20)
	private NotificationRecipientRole recipientRole;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private NotificationCategory category;

	@Column(nullable = false, length = 150)
	private String title;

	@Column(nullable = false, columnDefinition = "TEXT")
	private String message;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private NotificationPriority priority = NotificationPriority.MEDIUM;

	@Column(name = "read_flag", nullable = false)
	private boolean read;

	@Column(name = "related_entity_id", length = 50)
	private String relatedEntityId;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false)
	private LocalDateTime createdAt;
}
