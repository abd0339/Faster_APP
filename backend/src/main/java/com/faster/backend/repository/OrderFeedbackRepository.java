package com.faster.backend.repository;

import com.faster.backend.entity.OrderFeedback;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OrderFeedbackRepository
        extends JpaRepository<OrderFeedback, Long> {

    // One feedback per order — used to reject duplicate submission
    Optional<OrderFeedback> findByOrderId(Long orderId);
    boolean existsByOrderId(Long orderId);

    // Admin — newest first
    List<OrderFeedback> findAllByOrderByIdDesc(Pageable page);

    // Admin — the queue that actually needs attention:
    // negative feedback not yet resolved
    List<OrderFeedback> findByDriverThumbsUpFalseAndResolvedFalseOrderByCreatedAtAsc();

    // Driver's own average rating — used on driver profile /
    // admin driver detail view. COALESCE avoids returning null
    // when a driver has zero ratings yet.
    @Query("SELECT COALESCE(AVG(f.driverStars), 0) FROM OrderFeedback f " +
           "WHERE f.driverId = :driverId AND f.driverStars IS NOT NULL")
    Double getDriverAverageRating(@Param("driverId") Long driverId);

    @Query("SELECT COUNT(f) FROM OrderFeedback f " +
           "WHERE f.driverId = :driverId AND f.driverStars IS NOT NULL")
    Long getDriverRatingCount(@Param("driverId") Long driverId);

    // Merchant's own average rating — same idea
    @Query("SELECT COALESCE(AVG(f.merchantStars), 0) FROM OrderFeedback f " +
           "WHERE f.merchantId = :merchantId AND f.merchantStars IS NOT NULL")
    Double getMerchantAverageRating(@Param("merchantId") Long merchantId);

    @Query("SELECT COUNT(f) FROM OrderFeedback f " +
           "WHERE f.merchantId = :merchantId AND f.merchantStars IS NOT NULL")
    Long getMerchantRatingCount(@Param("merchantId") Long merchantId);

    // The same for a list of stores, in one query
    @Query("SELECT f.merchantId AS merchantId, AVG(f.merchantStars) AS average, COUNT(f) AS count " +
           "FROM OrderFeedback f " +
           "WHERE f.merchantId IN :merchantIds AND f.merchantStars IS NOT NULL " +
           "GROUP BY f.merchantId")
    List<StoreRating> findStoreRatings(@Param("merchantIds") List<Long> merchantIds);

    // How many times each number of stars was given: [stars, count]
    @Query("SELECT f.merchantStars, COUNT(f) FROM OrderFeedback f " +
           "WHERE f.merchantId = :merchantId AND f.merchantStars IS NOT NULL " +
           "GROUP BY f.merchantStars")
    List<Object[]> countStoreStars(@Param("merchantId") Long merchantId);

    // ─── Written reviews ──────────────────────────────
    // Not those of customers an admin has blocked.
    @Query("SELECT f.id AS id, f.customerId AS customerId, u.fullName AS fullName, " +
           "f.merchantStars AS stars, f.storeReview AS text, f.createdAt AS createdAt " +
           "FROM OrderFeedback f JOIN User u ON u.id = f.customerId " +
           "WHERE f.merchantId = :merchantId AND f.storeReview IS NOT NULL " +
           "AND f.reviewHidden = false AND f.id < :before " +
           "AND (u.isBlocked IS NULL OR u.isBlocked = false) " +
           "ORDER BY f.id DESC")
    List<PublicReview> findPublicReviews(@Param("merchantId") Long merchantId,
            @Param("before") long before, Pageable page);

    // 0 when this user has reported it before
    @Modifying
    @Query(value = "INSERT INTO review_reports (feedback_id, user_id) VALUES (:reviewId, :userId) " +
           "ON CONFLICT DO NOTHING", nativeQuery = true)
    int addReport(@Param("reviewId") Long reviewId, @Param("userId") Long userId);

    @Query(value = "SELECT count(*) FROM review_reports WHERE feedback_id = :reviewId",
           nativeQuery = true)
    long countReports(@Param("reviewId") Long reviewId);

    @Modifying
    @Query(value = "DELETE FROM review_reports WHERE feedback_id = :reviewId", nativeQuery = true)
    void deleteReports(@Param("reviewId") Long reviewId);

    // [review, number of reports]
    @Query(value = "SELECT feedback_id, count(*) FROM review_reports GROUP BY feedback_id",
           nativeQuery = true)
    List<Object[]> countAllReports();

    // ─── A customer deletes the account ───────────────
    @Modifying
    @Query("UPDATE OrderFeedback f SET f.storeReview = null WHERE f.customerId = :userId")
    void eraseReviewsOf(@Param("userId") Long userId);

    @Modifying
    @Query(value = "DELETE FROM review_reports WHERE user_id = :userId", nativeQuery = true)
    void deleteReportsOf(@Param("userId") Long userId);
}