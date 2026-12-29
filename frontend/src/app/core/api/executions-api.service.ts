import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import {
  AuditSummary,
  ExecutionDetail,
  ExecutionSearchFilter,
  ExecutionSummary,
  PageResult,
} from '../models/audit.models';

@Injectable({ providedIn: 'root' })
export class ExecutionsApiService {
  constructor(private readonly http: HttpClient) {}

  search(filter: ExecutionSearchFilter): Observable<PageResult<ExecutionSummary>> {
    const params: Record<string, string> = {};
    Object.entries(filter).forEach(([key, value]) => {
      if (value !== undefined && value !== null && value !== '') {
        params[key] = String(value);
      }
    });
    return this.http.get<PageResult<ExecutionSummary>>('/api/executions', { params });
  }

  getById(id: string): Observable<ExecutionDetail> {
    return this.http.get<ExecutionDetail>(`/api/executions/${id}`);
  }

  /** Aggregates over whole UTC days; `from`/`to` are yyyy-MM-dd and both inclusive. */
  summary(from: string, to: string, modelKey?: string | null): Observable<AuditSummary> {
    const params: Record<string, string> = { from, to };
    if (modelKey) {
      params['modelKey'] = modelKey;
    }
    return this.http.get<AuditSummary>('/api/audit/summary', { params });
  }
}
