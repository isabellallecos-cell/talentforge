package com.talentforge.api.it;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * A fresh synthetic organization written straight to the database, with
 * random IDs, slug and emails so tests never see each other's rows.
 */
final class TestOrganization {

    static final String PASSWORD = "integration-pass-123456";

    final UUID id;
    final String slug;
    private final JdbcTemplate jdbc;
    private final String passwordHash;
    private final String tag;

    private TestOrganization(JdbcTemplate jdbc, String passwordHash) {
        this.jdbc = jdbc;
        this.passwordHash = passwordHash;
        this.id = UUID.randomUUID();
        this.tag = id.toString().substring(0, 8);
        this.slug = "it-" + tag;
        jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, ?, ?)",
                id, "Integration " + tag + " (synthetic)", slug);
    }

    static TestOrganization create(JdbcTemplate jdbc, PasswordEncoder encoder) {
        return new TestOrganization(jdbc, encoder.encode(PASSWORD));
    }

    record Member(UUID id, String email) {
    }

    record Posting(UUID id, UUID requisitionId) {
    }

    Member member(String role) {
        UUID userId = UUID.randomUUID();
        String email = role.replace('_', '-') + "-" + userId.toString().substring(0, 8) + "@" + tag + ".example.org";
        jdbc.update("INSERT INTO app_users (id, email, display_name, password_hash) VALUES (?, ?, ?, ?)",
                userId, email, "Test " + role, passwordHash);
        jdbc.update("INSERT INTO memberships (organization_id, user_id, role) VALUES (?, ?, ?)", id, userId, role);
        return new Member(userId, email);
    }

    void removeMember(Member member) {
        jdbc.update("DELETE FROM memberships WHERE organization_id = ? AND user_id = ?", id, member.id());
    }

    /** An approved requisition (submitted by the recruiter, approved by the manager) with an open posting. */
    Posting openPosting(Member recruiter, Member hiringManager) {
        UUID requisition = UUID.randomUUID();
        UUID posting = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO job_requisitions (id, organization_id, title, department, location, employment_type,
                    headcount, hiring_manager_id, status, created_by, submitted_by, submitted_at, decided_by, decided_at)
                VALUES (?, ?, 'Platform Engineer', 'Engineering', 'Remote', 'full_time', 1, ?, 'approved',
                    ?, ?, now() - interval '3 days', ?, now() - interval '2 days')
                """, requisition, id, hiringManager.id(), recruiter.id(), recruiter.id(), hiringManager.id());
        jdbc.update("""
                INSERT INTO job_postings (id, organization_id, requisition_id, title, department, location,
                    employment_type, published_by, published_at)
                VALUES (?, ?, ?, 'Platform Engineer', 'Engineering', 'Remote', 'full_time', ?, now() - interval '1 day')
                """, posting, id, requisition, recruiter.id());
        return new Posting(posting, requisition);
    }

    /** An application in the given stage at version 0. */
    UUID application(Posting posting, String stage) {
        UUID applicant = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        jdbc.update("INSERT INTO applicants (id, organization_id, email, full_name) VALUES (?, ?, ?, ?)",
                applicant, id, "candidate-" + applicant.toString().substring(0, 8) + "@example.org", "Candidate " + tag);
        jdbc.update("""
                INSERT INTO applications (id, organization_id, job_posting_id, applicant_id, stage,
                    consented_at, submitted_at, stage_changed_at)
                VALUES (?, ?, ?, ?, ?, now() - interval '1 day', now() - interval '1 day', now() - interval '1 day')
                """, application, id, posting.id(), applicant, stage);
        return application;
    }
}
