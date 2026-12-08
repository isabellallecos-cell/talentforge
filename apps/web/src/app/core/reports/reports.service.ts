import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { DateRange, FunnelReport } from './funnel.models';

/** Recruiting reports (`/v1/organizations/{id}/reports/…`). */
@Injectable({ providedIn: 'root' })
export class ReportsApi {
  private readonly http = inject(HttpClient);

  funnel(organizationId: string, range: DateRange, postingId: string | null): Observable<FunnelReport> {
    let params = new HttpParams().set('from', range.from).set('to', range.to);
    if (postingId) {
      params = params.set('postingId', postingId);
    }
    return this.http.get<FunnelReport>(`/v1/organizations/${encodeURIComponent(organizationId)}/reports/funnel`, {
      params,
    });
  }
}
