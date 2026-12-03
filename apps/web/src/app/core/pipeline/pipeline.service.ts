import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { PipelineBoard, Stage } from './pipeline.models';

/** Pipeline board and stage moves (`/v1/organizations/{id}/jobs/{pid}/applications`, `…/applications/{aid}/stage`). */
@Injectable({ providedIn: 'root' })
export class PipelineApi {
  private readonly http = inject(HttpClient);

  board(organizationId: string, postingId: string, stage: Stage | null): Observable<PipelineBoard> {
    const params = stage ? new HttpParams().set('stage', stage) : undefined;
    return this.http.get<PipelineBoard>(
      `/v1/organizations/${encodeURIComponent(organizationId)}/jobs/${encodeURIComponent(postingId)}/applications`,
      { params },
    );
  }

  move(organizationId: string, applicationId: string, stage: Stage, version: number, reason: string | null) {
    return this.http.post<unknown>(
      `/v1/organizations/${encodeURIComponent(organizationId)}/applications/${encodeURIComponent(applicationId)}/stage`,
      { stage, version, reason },
    );
  }
}
