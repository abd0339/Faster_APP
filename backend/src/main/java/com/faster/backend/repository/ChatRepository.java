package com.faster.backend.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.faster.backend.entity.ChatMessage;

/** A chat is one order with one of its drivers. */
public interface ChatRepository extends JpaRepository<ChatMessage, Long> {

    /** 0 when this message has arrived before. */
    @Modifying
    @Query(value = "INSERT INTO chat_messages (order_id, driver_id, sender_id, client_id, text, created_at) " +
           "VALUES (:orderId, :driverId, :senderId, :clientId, :text, :now) " +
           "ON CONFLICT (order_id, sender_id, client_id) DO NOTHING", nativeQuery = true)
    int add(@Param("orderId") Long orderId, @Param("driverId") Long driverId,
            @Param("senderId") Long senderId, @Param("clientId") String clientId,
            @Param("text") String text, @Param("now") LocalDateTime now);

    Optional<ChatMessage> findByOrderIdAndSenderIdAndClientId(Long orderId, Long senderId, String clientId);

    List<ChatMessage> findByOrderIdAndDriverIdAndIdGreaterThanOrderById(
            Long orderId, Long driverId, Long after);

    List<ChatMessage> findByOrderIdOrderById(Long orderId);

    // ─── How far each side has read ───────────────────
    // Never further than the newest message, and never back.
    @Modifying
    @Query(value = "INSERT INTO chat_reads (order_id, driver_id, user_id, last_read_id, updated_at) " +
           "SELECT :orderId, :driverId, :userId, MAX(id), :now FROM chat_messages " +
           "WHERE order_id = :orderId AND driver_id = :driverId AND id <= :lastId HAVING MAX(id) IS NOT NULL " +
           "ON CONFLICT (order_id, driver_id, user_id) DO UPDATE SET " +
           "last_read_id = EXCLUDED.last_read_id, updated_at = EXCLUDED.updated_at " +
           "WHERE chat_reads.last_read_id < EXCLUDED.last_read_id", nativeQuery = true)
    int markRead(@Param("orderId") Long orderId, @Param("driverId") Long driverId,
            @Param("userId") Long userId, @Param("lastId") Long lastId, @Param("now") LocalDateTime now);

    @Query(value = "SELECT COALESCE(MAX(last_read_id), 0) FROM chat_reads " +
           "WHERE order_id = :orderId AND driver_id = :driverId AND user_id = :userId", nativeQuery = true)
    long lastRead(@Param("orderId") Long orderId, @Param("driverId") Long driverId,
            @Param("userId") Long userId);

    // ─── Deleted after some days ──────────────────────
    @Modifying
    @Query("DELETE FROM ChatMessage m WHERE m.createdAt < :before")
    int deleteOlderThan(@Param("before") LocalDateTime before);

    @Modifying
    @Query(value = "DELETE FROM chat_reads WHERE updated_at < :before", nativeQuery = true)
    int deleteReadsOlderThan(@Param("before") LocalDateTime before);

    // ─── An admin opened a chat ───────────────────────
    @Modifying
    @Query(value = "INSERT INTO chat_openings (order_id, admin_id, opened_at) " +
           "VALUES (:orderId, :adminId, :now)", nativeQuery = true)
    void noteOpening(@Param("orderId") Long orderId, @Param("adminId") Long adminId,
            @Param("now") LocalDateTime now);
}
