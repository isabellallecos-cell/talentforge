import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { Interview } from '../interviews/interviews.models';
import { SaveScorecardRequest, Scorecard, ScorecardTemplate } from './scorecards.models';

/** The caller's own scorecards (`…/interviews/{iid}/scorecards/mine`) and the interviews they sit on. */
@Injectable({ providedIn: 'root' })
export class ScorecardsApi {
  private readonly http = inject(HttpClient);

  template(): Observable<ScorecardTemplate> {
    return this.http.get<ScorecardTemplate>('/v1/scorecard-template');
  }

  /** Upcoming interviews plus those that ended in the last `recentDays` days (0–30). */
  myInterviews(organizationId: string, recentDays: number): Observable<Interview[]> {
    return this.http.get<Interview[]>(`${this.organizationPath(organizationId)}/interviews/mine`, {
      params: { recentDays },
    });
  }

  interview(organizationId: string, interviewId: string): Observable<Interview> {
    return this.http.get<Interview>(this.interviewPath(organizationId, interviewId));
  }

  mine(organizationId: string, interviewId: string): Observable<Scorecard> {
    return this.http.get<Scorecard>(`${this.interviewPath(organizationId, interviewId)}/scorecards/mine`);
  }

  save(organizationId: string, interviewId: string, request: SaveScorecardRequest): Observable<Scorecard> {
    return this.http.put<Scorecard>(`${this.interviewPath(organizationId, interviewId)}/scorecards/mine`, request);
  }

  submit(organizationId: string, interviewId: string, version: number): Observable<Scorecard> {
    return this.http.post<Scorecard>(`${this.interviewPath(organizationId, interviewId)}/scorecards/mine/submit`, {
      version,
    });
  }

  private organizationPath(organizationId: string): string {
    return `/v1/organizations/${encodeURIComponent(organizationId)}`;
  }

  private interviewPath(organizationId: string, interviewId: string): string {
    return `${this.organizationPath(organizationId)}/interviews/${encodeURIComponent(interviewId)}`;
  }
}
