package com.shivang.crm.modules.meeting.connect;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ConnectProcessedEventRepository extends JpaRepository<ConnectProcessedEvent, String> {
}
