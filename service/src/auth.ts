const encoder = new TextEncoder();
const tokenPattern = /^[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]$/;
const installIdPattern = /^[A-Za-z0-9_-]{1,64}$/;
const digestPattern = /^[a-f0-9]{64}$/;

type Installation = { id: string; sha256: string };

export class InstallConfigurationError extends Error {}

function parseInstallations(configuration: string | undefined): Installation[] {
    if (configuration === undefined || configuration.length > 8192) {
        throw new InstallConfigurationError();
    }

    let raw: unknown;
    try {
        raw = JSON.parse(configuration);
    } catch {
        throw new InstallConfigurationError();
    }
    if (!Array.isArray(raw) || raw.length < 1 || raw.length > 32) {
        throw new InstallConfigurationError();
    }

    const ids = new Set<string>();
    const digests = new Set<string>();
    return raw.map((item: unknown) => {
        if (typeof item !== "object" || item === null || Object.keys(item).length !== 2 ||
            !("id" in item) || !("sha256" in item) ||
            typeof item.id !== "string" || !installIdPattern.test(item.id) ||
            typeof item.sha256 !== "string" || !digestPattern.test(item.sha256) ||
            ids.has(item.id) || digests.has(item.sha256)) {
            throw new InstallConfigurationError();
        }
        ids.add(item.id);
        digests.add(item.sha256);
        return { id: item.id, sha256: item.sha256 };
    });
}

export async function authenticate(
    authorization: string | null,
    configuration: string | undefined,
): Promise<{ id: string; token: string } | null> {
    const installations = parseInstallations(configuration);
    if (authorization?.slice(0, 7).toLowerCase() !== "bearer ") return null;
    const token = authorization.slice(7);
    if (!tokenPattern.test(token)) return null;

    const candidate = await crypto.subtle.digest("SHA-256", encoder.encode(token));
    let installId: string | undefined;
    for (const installation of installations) {
        const expected = new Uint8Array(32);
        for (let i = 0; i < expected.length; i++) {
            expected[i] = Number.parseInt(installation.sha256.slice(i * 2, i * 2 + 2), 16);
        }
        if (crypto.subtle.timingSafeEqual(candidate, expected)) installId = installation.id;
    }
    return installId === undefined ? null : { id: installId, token };
}

// Binding an explicit retry to its approved content needs only a keyed fingerprint.
// Rotation invalidates outstanding retries without replacing the installation's quota identity.
export async function retryFingerprint(token: string, content: string): Promise<string> {
    const key = await crypto.subtle.importKey(
        "raw", encoder.encode(token), { name: "HMAC", hash: "SHA-256" }, false, ["sign"],
    );
    const bytes = new Uint8Array(await crypto.subtle.sign("HMAC", key, encoder.encode(content)));
    return Array.from(bytes, (value) => value.toString(16).padStart(2, "0")).join("");
}
