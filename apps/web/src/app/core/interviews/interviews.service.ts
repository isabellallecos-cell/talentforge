import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { Role } from '../auth/auth.models';
import { Stage } from '../pipeline/pipeline.models';
import { Interview, ScheduleRequest } from './interviews.models';

/** The parts of `GET …/applications/{aid}` this page shows (contact details are not displayed). */
export interface ApplicationSummary {
  id: string;
  jobPostingId: string;
  applicant: { id: string; fullName: string };
  stage: Stage;
  version: number;
}

export interface MemberOption {
  userId: string;
  displayName: string;
  role: Role;
}

/** Interview scheduling (`/v1/organizations/{id}/applications/{aid}/interviews`, `…/interviews/{iid}/cancel`). */
@Injectable({ providedIn: 'root' })
export class InterviewsApi {
  private readonly http = inject(HttpClient);

  application(organizationId: string, applicationId: string): Observable<ApplicationSummary> {
    return this.http.get<ApplicationSummary>(this.applicationPath(organizationId, applicationId));
  }

  list(organizationId: string, applicationId: string): Observable<Interview[]> {
    return this.http.get<Interview[]>(`${this.applicationPath(organizationId, applicationId)}/interviews`);
  }

  schedule(organizationId: string, applicationId: string, request: ScheduleRequest): Observable<Interview> {
    return this.http.post<Interview>(`${this.applicationPath(organizationId, applicationId)}/interviews`, request);
  }

  cancel(organizationId: string, interviewId: string, version: number, reason: string): Observable<Interview> {
    return this.http.post<Interview>(
      `/v1/organizations/${encodeURIComponent(organizationId)}/interviews/${encodeURIComponent(interviewId)}/cancel`,
      { version, reason },
    );
  }

  members(organizationId: string): Observable<MemberOption[]> {
    return this.http.get<MemberOption[]>(`/v1/organizations/${encodeURIComponent(organizationId)}/members`);
  }

  private applicationPath(organizationId: string, applicationId: string): string {
    return `/v1/organizations/${encodeURIComponent(organizationId)}/applications/${encodeURIComponent(applicationId)}`;
  }
}
