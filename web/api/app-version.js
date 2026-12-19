// Vercel Serverless Function: GET /api/app-version
// Reads latest release from Supabase `app_releases`, falling back to GitHub Releases API.

const GITHUB_REPO = process.env.GITHUB_REPO || 'yenneangchea/khmervoice-ksit-suite';
const DEFAULT_APK_URL = `https://github.com/${GITHUB_REPO}/releases/latest/download/KhmerVoiceAISuite.apk`;

export default async function handler(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Methods', 'GET, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type, Authorization');

  if (req.method === 'OPTIONS') {
    return res.status(204).end();
  }

  const supabaseUrl = process.env.NEXT_PUBLIC_SUPABASE_URL;
  const supabaseKey = process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY;

  // 1. Try Supabase app_releases first if configured
  if (
    supabaseUrl &&
    supabaseKey &&
    !supabaseUrl.includes('<PASTE_') &&
    !supabaseKey.includes('<PASTE_')
  ) {
    try {
      const r = await fetch(
        `${supabaseUrl.replace(/\/$/, '')}/rest/v1/app_releases?select=version_code,version_name,apk_url,release_notes&order=version_code.desc&limit=1`,
        {
          headers: {
            apikey: supabaseKey,
            Authorization: `Bearer ${supabaseKey}`
          }
        }
      );
      if (r.ok) {
        const rows = await r.json();
        if (Array.isArray(rows) && rows.length > 0) {
          const latest = rows[0];
          return res.status(200).json({
            versionCode: Number(latest.version_code) || 1,
            versionName: latest.version_name || '1.0.0',
            apkUrl: latest.apk_url || DEFAULT_APK_URL,
            releaseNotes: latest.release_notes || 'Latest release'
          });
        }
      }
    } catch (_) {
      // Fall through to GitHub Releases API
    }
  }

  // 2. Fallback to GitHub Releases API
  try {
    const ghRes = await fetch(`https://api.github.com/repos/${GITHUB_REPO}/releases/latest`, {
      headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'KhmerVoiceAI-Updater' }
    });
    if (ghRes.ok) {
      const release = await ghRes.json();
      const tag = String(release.tag_name || 'v1.0.1');
      const parts = tag.replace(/^v/i, '').split('.').map((n) => parseInt(n, 10));
      const versionCode = Number.isFinite(parts[2]) ? parts[2] : 1;
      const asset = (release.assets || []).find((a) => String(a.name || '').endsWith('.apk'));
      return res.status(200).json({
        versionCode,
        versionName: tag.replace(/^v/i, ''),
        apkUrl: asset?.browser_download_url || DEFAULT_APK_URL,
        releaseNotes: release.body || release.name || 'Latest GitHub release'
      });
    }
  } catch (_) {
    // Fall through to safe default
  }

  return res.status(200).json({
    versionCode: 1,
    versionName: '1.0.0',
    apkUrl: DEFAULT_APK_URL,
    releaseNotes: 'Initial release'
  });
}

