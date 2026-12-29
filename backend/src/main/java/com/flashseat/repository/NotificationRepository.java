package com.flashseat.repository;

import com.flashseat.model.Notification;
import com.flashseat.model.NotificationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {
    Optional<Notification> findTopByBookingIdOrderByCreatedAtDesc(UUID bookingId);

    long countByStatus(NotificationStatus status);
}
