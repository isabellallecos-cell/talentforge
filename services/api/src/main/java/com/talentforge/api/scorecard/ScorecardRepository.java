package com.talentforge.api.scorecard;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScorecardRepository extends JpaRepository<Scorecard, UUID> {

    Optional<Scorecard> findByOrganizationIdAndInterviewIdAndAuthorId(UUID organizationId, UUID interviewId,
            UUID authorId);

    List<Scorecard> findByOrganizationIdAndInterviewIdIn(UUID organizationId, Collection<UUID> interviewIds);
}
