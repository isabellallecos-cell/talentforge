package com.talentforge.api.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

class SchedulingLocksTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID A = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID B = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Test
    void keysAreStableAndSeparatePerKindOrganizationAndPerson() {
        assertThat(SchedulingLocks.key("interviewer", ORG, A)).isEqualTo(SchedulingLocks.key("interviewer", ORG, A));
        assertThat(Set.of(
                SchedulingLocks.key("interviewer", ORG, A),
                SchedulingLocks.key("interviewer", ORG, B),
                SchedulingLocks.key("applicant", ORG, A),
                SchedulingLocks.key("interviewer", B, A))).hasSize(4);
    }

    @Test
    void locksEveryoneOnceInAscendingKeyOrder() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        new SchedulingLocks(jdbc).lock(ORG, List.of(B, A), A);

        ArgumentCaptor<Object> keys = ArgumentCaptor.forClass(Object.class);
        verify(jdbc, org.mockito.Mockito.times(3))
                .query(anyString(), any(RowCallbackHandler.class), keys.capture());
        List<Long> taken = new ArrayList<>();
        keys.getAllValues().forEach(k -> taken.add((Long) k));
        assertThat(taken).isSorted().doesNotHaveDuplicates().containsExactlyInAnyOrder(
                SchedulingLocks.key("interviewer", ORG, A),
                SchedulingLocks.key("interviewer", ORG, B),
                SchedulingLocks.key("applicant", ORG, A));
    }
}
