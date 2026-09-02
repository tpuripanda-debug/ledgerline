package com.ledgerline.outbox;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * SKIP LOCKED lets multiple relay instances (or a relay racing a manual
     * retry) poll concurrently without blocking on each other's in-flight
     * batch — each row is claimed by exactly one poller. The lock is taken
     * explicitly in the SQL itself (not via {@code @Lock}, which Hibernate
     * rejects on a native query) so this must run inside a transaction.
     */
    @Query(value = "select * from outbox_events where published = false " +
            "order by created_at asc limit :limit for update skip locked", nativeQuery = true)
    List<OutboxEvent> lockNextUnpublishedBatch(@Param("limit") int limit);
}
