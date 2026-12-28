package com.bugplatform.core;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AnalysisJobRepository extends JpaRepository<AnalysisJobRecord, String> {
    List<AnalysisJobRecord> findAllByOrderByCompletedAtDesc();
}
