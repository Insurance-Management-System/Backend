package com.insurance.service;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.insurance.custom_exception.InvalidRequestException;
import com.insurance.custom_exception.ResourceNotFoundException;
import com.insurance.dtos.NotificationDto;
import com.insurance.dtos.NotificationWriteRequest;
import com.insurance.entities.Customer;
import com.insurance.entities.NotificationCategory;
import com.insurance.entities.NotificationPriority;
import com.insurance.entities.NotificationRecipientRole;
import com.insurance.entities.NotificationRecord;
import com.insurance.repository.CustomerRepository;
import com.insurance.repository.NotificationRecordRepository;
import com.insurance.util.IdFormat;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional
public class NotificationService {

	private final NotificationRecordRepository notifications;
	private final CustomerRepository customers;

	// This deployment has a single administrator account; system-generated admin alerts are
	// addressed to it directly so every notification (including admin ones) always has a concrete
	// recipientUserId, matching the same per-recipient model used for customers. Configurable in
	// case the seeded admin's userId ever changes.
	@Value("${app.notifications.admin-user-id:1}")
	private Long adminUserId;

	@Transactional(readOnly = true)
	public List<NotificationDto> getVisibleNotifications(Long forUserId, boolean isAdmin) {
		NotificationRecipientRole role = isAdmin ? NotificationRecipientRole.ADMIN : NotificationRecipientRole.CUSTOMER;
		Long recipientUserId = isAdmin ? adminUserId : forUserId;
		return notifications.findByRecipientUserIdAndRecipientRoleOrderByCreatedAtDesc(recipientUserId, role).stream()
				.map(this::toDto)
				.toList();
	}

	public NotificationDto create(NotificationWriteRequest request) {
		NotificationCategory category = parseCategory(request.category());
		if (request.userId() == null) {
			// Broadcast: fan out into one independent row per customer, never a shared row.
			NotificationDto last = null;
			for (Customer customer : customers.findAll()) {
				last = writeCustomerNotification(customer.getUserId(), request.title(), request.message(), category,
						NotificationPriority.MEDIUM, null);
			}
			notifyAdmin("Notification sent successfully",
					"Your broadcast \"" + request.title() + "\" was sent to all customers.", NotificationCategory.SYSTEM,
					NotificationPriority.LOW, null);
			return last;
		}
		NotificationDto dto = writeCustomerNotification(request.userId(), request.title(), request.message(), category,
				NotificationPriority.MEDIUM, null);
		notifyAdmin("Notification sent successfully",
				"Your notification \"" + request.title() + "\" was sent to the selected customer.",
				NotificationCategory.SYSTEM, NotificationPriority.LOW, null);
		return dto;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void notifyCustomer(Long userId, String title, String message, NotificationCategory category,
			NotificationPriority priority, String relatedEntityId) {
		writeCustomerNotification(userId, title, message, category, priority, relatedEntityId);
	}

	private NotificationDto writeCustomerNotification(Long userId, String title, String message,
			NotificationCategory category, NotificationPriority priority, String relatedEntityId) {
		NotificationRecord note = new NotificationRecord();
		note.setRecipientUserId(userId);
		note.setRecipientRole(NotificationRecipientRole.CUSTOMER);
		note.setTitle(title);
		note.setMessage(message);
		note.setCategory(category);
		note.setPriority(priority);
		note.setRelatedEntityId(relatedEntityId);
		return toDto(notifications.save(note));
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void notifyAdmin(String title, String message, NotificationCategory category, NotificationPriority priority,
			String relatedEntityId) {
		NotificationRecord note = new NotificationRecord();
		note.setRecipientUserId(adminUserId);
		note.setRecipientRole(NotificationRecipientRole.ADMIN);
		note.setTitle(title);
		note.setMessage(message);
		note.setCategory(category);
		note.setPriority(priority);
		note.setRelatedEntityId(relatedEntityId);
		notifications.save(note);
	}

	public NotificationDto markRead(String id, Long callerUserId, boolean isAdmin) {
		NotificationRecord note = notifications.findById(IdFormat.parseNumericId(id))
				.orElseThrow(() -> new ResourceNotFoundException("Notification not found: " + id));
		requireOwnership(note, callerUserId, isAdmin);
		note.setRead(true);
		return toDto(note);
	}

	public void markAllRead(Long callerUserId, boolean isAdmin) {
		NotificationRecipientRole role = isAdmin ? NotificationRecipientRole.ADMIN : NotificationRecipientRole.CUSTOMER;
		Long recipientUserId = isAdmin ? adminUserId : callerUserId;
		for (NotificationRecord note : notifications.findByRecipientUserIdAndRecipientRoleAndReadFalse(recipientUserId,
				role)) {
			note.setRead(true);
		}
	}

	private void requireOwnership(NotificationRecord note, Long callerUserId, boolean isAdmin) {
		NotificationRecipientRole expectedRole = isAdmin ? NotificationRecipientRole.ADMIN
				: NotificationRecipientRole.CUSTOMER;
		Long expectedUserId = isAdmin ? adminUserId : callerUserId;
		if (note.getRecipientRole() != expectedRole || !note.getRecipientUserId().equals(expectedUserId)) {
			throw new InvalidRequestException("You are not allowed to access this notification.");
		}
	}

	private NotificationCategory parseCategory(String value) {
		try {
			return NotificationCategory.valueOf(value.toUpperCase());
		} catch (IllegalArgumentException ex) {
			throw new InvalidRequestException("Invalid notification category: " + value);
		}
	}

	private NotificationDto toDto(NotificationRecord n) {
		return new NotificationDto("n" + n.getNotificationId(), n.getTitle(), n.getMessage(), n.getCreatedAt().toString(),
				n.getCategory().name(), n.getPriority().name(), n.getRecipientRole().name(), n.isRead(),
				n.getRelatedEntityId());
	}
}
