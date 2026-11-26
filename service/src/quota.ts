import { DurableObject } from "cloudflare:workers";

export const ATTEMPT_COST_MICRO_USD = 7_750;
export const MAX_BUDGET_MICRO_USD = 2_000_000;
export const SERVICE_DEADLINE_MS = 25_000;

const MAX_INSTALL_DAILY_ATTEMPTS = 10;
const MAX_GLOBAL_MONTHLY_ATTEMPTS = 250;
const AMBIGUOUS_COOLDOWN_MS = 30_000;
const RETENTION_MS = 30 * 24 * 60 * 60 * 1000;

export type Settlement = "succeeded" | "temporary" | "rejected" | "unknown";

export interface ReservationInput {
    installId: string;
    operationId: string;
    requestId: string;
    attempt: 1 | 2;
    fingerprint: string;
    deadlineAt: number;
    approvedBudgetMicroUsd: number;
}

export type Lease = { installId: string; requestId: string; leaseId: string };
type Reservation = { ok: true; lease: Lease } |
    { ok: false; code: "quota" | "busy" | "duplicate" | "invalid" | "timeout" };

interface AttemptRow extends Record<string, SqlStorageValue> {
    request_id: string;
    status: string;
    fingerprint: string;
}

export class QuotaLedger extends DurableObject<Record<string, never>> {
    private readonly sql: SqlStorage;

    constructor(ctx: DurableObjectState, env: Record<string, never>) {
        super(ctx, env);
        this.sql = ctx.storage.sql;
        ctx.storage.transactionSync(() => {
            this.sql.exec(`
                CREATE TABLE IF NOT EXISTS proposal_attempts_v1 (
                    install_id TEXT NOT NULL,
                    operation_id TEXT NOT NULL,
                    request_id TEXT NOT NULL,
                    attempt INTEGER NOT NULL CHECK (attempt IN (1, 2)),
                    fingerprint TEXT NOT NULL,
                    utc_day TEXT NOT NULL,
                    utc_month TEXT NOT NULL,
                    cost_micro_usd INTEGER NOT NULL,
                    status TEXT NOT NULL CHECK (status IN ('reserved', 'succeeded', 'temporary', 'rejected', 'unknown')),
                    lease_id TEXT NOT NULL,
                    lease_until INTEGER NOT NULL,
                    purge_at INTEGER NOT NULL,
                    PRIMARY KEY (install_id, request_id),
                    UNIQUE (install_id, operation_id, attempt)
                );
            `);
            this.sql.exec("CREATE INDEX IF NOT EXISTS proposal_attempts_day ON proposal_attempts_v1 (install_id, utc_day)");
            this.sql.exec("CREATE INDEX IF NOT EXISTS proposal_attempts_month ON proposal_attempts_v1 (utc_month)");
            this.sql.exec("CREATE INDEX IF NOT EXISTS proposal_attempts_purge ON proposal_attempts_v1 (purge_at)");
        });
    }

    async reserve(input: ReservationInput): Promise<Reservation> {
        // The alarm can delete the last old row. Serialize scheduling and inserting
        // against that callback so each new row has a durable purge plan.
        return this.ctx.blockConcurrencyWhile(async () => {
            const initialMonth = new Date().toISOString().slice(0, 7);
            const nextPurge = purgeAfterMonth(initialMonth);
            const alarm = await this.ctx.storage.getAlarm();
            if (alarm === null || alarm > nextPurge) await this.ctx.storage.setAlarm(nextPurge);

            const now = Date.now();
            if (now >= input.deadlineAt || new Date(now).toISOString().slice(0, 7) !== initialMonth) {
                return { ok: false, code: "timeout" };
            }
            const result = this.ctx.storage.transactionSync(() => {
                this.sql.exec("DELETE FROM proposal_attempts_v1 WHERE purge_at <= ?", now);
                return this.reserveSync(input, now, nextPurge);
            });
            // No provider work can start until the transaction has committed.
            if (result.ok) await this.ctx.storage.sync();
            return result;
        });
    }

    async settle(lease: Lease, status: Settlement): Promise<boolean> {
        const changed = this.ctx.storage.transactionSync(() => {
            const sql = this.sql.exec(
                `UPDATE proposal_attempts_v1 SET status = ?
                 WHERE install_id = ? AND request_id = ? AND lease_id = ? AND status = 'reserved'`,
                status, lease.installId, lease.requestId, lease.leaseId,
            );
            return sql.rowsWritten === 1;
        });
        if (changed) await this.ctx.storage.sync();
        return changed;
    }

    async alarm(): Promise<void> {
        await this.ctx.blockConcurrencyWhile(async () => {
            const now = Date.now();
            const next = this.ctx.storage.transactionSync(() => {
                this.sql.exec("DELETE FROM proposal_attempts_v1 WHERE purge_at <= ?", now);
                return this.sql.exec<{ next_purge: number | null }>(
                    "SELECT MIN(purge_at) AS next_purge FROM proposal_attempts_v1",
                ).one().next_purge;
            });
            if (next !== null) await this.ctx.storage.setAlarm(next);
        });
    }

    private reserveSync(input: ReservationInput, now: number, purgeAt: number): Reservation {
        const day = new Date(now).toISOString().slice(0, 10);
        const month = day.slice(0, 7);
        const prior = this.sql.exec<AttemptRow>(
            `SELECT request_id, status, fingerprint FROM proposal_attempts_v1
             WHERE install_id = ? AND operation_id = ? ORDER BY attempt`,
            input.installId, input.operationId,
        ).toArray();
        const duplicateId = this.sql.exec(
            "SELECT request_id FROM proposal_attempts_v1 WHERE install_id = ? AND request_id = ?",
            input.installId, input.requestId,
        ).toArray().length > 0;
        if (duplicateId || prior.length >= input.attempt) return { ok: false, code: "duplicate" };

        if (input.attempt === 2 &&
            (prior[0]?.status !== "temporary" || prior[0].fingerprint !== input.fingerprint)) {
            return { ok: false, code: "invalid" };
        }
        if (this.sql.exec(
            `SELECT request_id FROM proposal_attempts_v1
             WHERE install_id = ? AND status IN ('reserved', 'unknown') AND lease_until > ? LIMIT 1`,
            input.installId, now,
        ).toArray().length > 0) {
            return { ok: false, code: "busy" };
        }

        const daily = this.sql.exec<{ attempts: number }>(
            "SELECT COUNT(*) AS attempts FROM proposal_attempts_v1 WHERE install_id = ? AND utc_day = ?",
            input.installId, day,
        ).one().attempts;
        const monthly = this.sql.exec<{ attempts: number; cost: number }>(
            `SELECT COUNT(*) AS attempts, COALESCE(SUM(cost_micro_usd), 0) AS cost
             FROM proposal_attempts_v1 WHERE utc_month = ?`,
            month,
        ).one();
        if (daily >= MAX_INSTALL_DAILY_ATTEMPTS || monthly.attempts >= MAX_GLOBAL_MONTHLY_ATTEMPTS ||
            monthly.cost + ATTEMPT_COST_MICRO_USD > input.approvedBudgetMicroUsd) {
            return { ok: false, code: "quota" };
        }

        const leaseId = crypto.randomUUID();
        this.sql.exec(
            `INSERT INTO proposal_attempts_v1 (
                install_id, operation_id, request_id, attempt, fingerprint, utc_day, utc_month,
                cost_micro_usd, status, lease_id, lease_until, purge_at
             ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'reserved', ?, ?, ?)`,
            input.installId, input.operationId, input.requestId, input.attempt, input.fingerprint,
            day, month, ATTEMPT_COST_MICRO_USD, leaseId, input.deadlineAt + AMBIGUOUS_COOLDOWN_MS, purgeAt,
        );
        return { ok: true, lease: { installId: input.installId, requestId: input.requestId, leaseId } };
    }
}

function purgeAfterMonth(month: string): number {
    const year = Number(month.slice(0, 4));
    const ordinal = Number(month.slice(5, 7));
    return Date.UTC(year, ordinal, 1) + RETENTION_MS;
}
