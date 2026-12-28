package com.faster.backend.repository;

import com.faster.backend.entity.MessageLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
public interface MessageLogRepository
        extends JpaRepository<MessageLog, Long> {

    // ─── Find all messages for a phone number ─────────
    // Used by admin to see all messages sent to a person
    List<MessageLog> findByRecipientPhoneOrderByCreatedAtDesc(
            String phone, Pageable page);

    // ─── Every message, newest first ─────────────────
    List<MessageLog> findByIdLessThanOrderByIdDesc(long before, Pageable page);

    // ─── Find all messages for an order ──────────────
    List<MessageLog> findByRelatedOrderIdOrderByCreatedAtDesc(
            Long orderId);

    // ─── Find by type ─────────────────────────────────
    List<MessageLog> findByMessageTypeOrderByCreatedAtDesc(
            MessageLog.MessageType type);

    // ─── Find failed messages ─────────────────────────
    // Used for retry logic or admin alerts
    List<MessageLog> findByStatusOrderByCreatedAtDesc(
            MessageLog.DeliveryStatus status, Pageable page);

    // ─── Used by the Twilio status webhook ────────────
    // Looks up the log entry(ies) for a given provider
    // message ID so the status webhook can update
    // DeliveryStatus.DELIVERED / FAILED after the fact.
    List<MessageLog> findByProviderMessageId(String providerMessageId);

    void deleteByRecipientPhone(String phone);

    // Twilio can report one failure twice: only the first caller gets 1.
    @Transactional
    @Modifying
    @Query("update MessageLog m set m.status = :failed, m.errorMessage = :error "
            + "where m.id = :id and m.status <> :failed")
    int markFailedOnce(@Param("id") Long id, @Param("error") String error,
            @Param("failed") MessageLog.DeliveryStatus failed);
}
