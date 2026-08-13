package com.insurance.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.insurance.entities.NotificationRecipientRole;
import com.insurance.entities.NotificationRecord;

@Repository
public interface NotificationRecordRepository extends JpaRepository<NotificationRecord, Long> {
	List<NotificationRecord> findByRecipientUserIdAndRecipientRoleOrderByCreatedAtDesc(Long recipientUserId,
			NotificationRecipientRole recipientRole);
	List<NotificationRecord> findByRecipientUserIdAndRecipientRoleAndReadFalse(Long recipientUserId,
			NotificationRecipientRole recipientRole);
}
