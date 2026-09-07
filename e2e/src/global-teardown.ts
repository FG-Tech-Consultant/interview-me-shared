/**
 * Global teardown - runs after all tests complete.
 * Safety net that cleans up any remaining test accounts using the internal cleanup endpoint.
 */
export default async function globalTeardown() {
  const apiKey = process.env.TEST_CLEANUP_API_KEY || 'test-cleanup-secret-key-dev';
  const envConfig = {
    dev: 'https://dev-apps.fhgomes.com/interviewme-app',
    prod: 'https://apps.fhgomes.com/interviewme-app',
    local: 'http://localhost:8081/interviewme-app',
  };
  const testEnv = (process.env.TEST_ENV || 'dev') as keyof typeof envConfig;
  const baseUrl = process.env.BASE_URL || envConfig[testEnv];

  try {
    const response = await fetch(`${baseUrl}/api/internal/test/cleanup`, {
      method: 'DELETE',
      headers: {
        'X-Test-Api-Key': apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ emailPattern: 'e2e-%@interview-me.dev' }),
    });

    if (response.ok) {
      const result = await response.json();
      console.log(`[global-teardown] Cleaned up ${result.deletedAccounts} e2e-* accounts`);
    }

    // Also clean up slug test accounts
    const slugResponse = await fetch(`${baseUrl}/api/internal/test/cleanup`, {
      method: 'DELETE',
      headers: {
        'X-Test-Api-Key': apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ emailPattern: 'slug-%@interview-me.dev' }),
    });

    if (slugResponse.ok) {
      const slugResult = await slugResponse.json();
      console.log(`[global-teardown] Cleaned up ${slugResult.deletedAccounts} slug-* accounts`);
    }

    // Clean up full-flow test accounts
    const flowResponse = await fetch(`${baseUrl}/api/internal/test/cleanup`, {
      method: 'DELETE',
      headers: {
        'X-Test-Api-Key': apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ emailPattern: 'full-flow-%@interview-me.dev' }),
    });

    if (flowResponse.ok) {
      const flowResult = await flowResponse.json();
      console.log(`[global-teardown] Cleaned up ${flowResult.deletedAccounts} full-flow-* accounts`);
    }

    // Clean up dupslug test accounts
    const dupResponse = await fetch(`${baseUrl}/api/internal/test/cleanup`, {
      method: 'DELETE',
      headers: {
        'X-Test-Api-Key': apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ emailPattern: 'dupslug-%@interview-me.dev' }),
    });

    if (dupResponse.ok) {
      const dupResult = await dupResponse.json();
      console.log(`[global-teardown] Cleaned up ${dupResult.deletedAccounts} dupslug-* accounts`);
    }

    // Clean up all remaining test accounts matching common patterns
    const patterns = [
      'login-%@interview-me.dev',
      'register-%@interview-me.dev',
      'register-ui-%@interview-me.dev',
      'duplicate-%@interview-me.dev',
      'wrong-pw-%@interview-me.dev',
      'dup-reg-%@interview-me.dev',
      'profile-update-%@interview-me.dev',
      'settings-%@interview-me.dev',
      'profile-assoc-%@interview-me.dev',
      'skills-crud-%@interview-me.dev',
      'projects-crud-%@interview-me.dev',
      'public-chat-%@interview-me.dev',
      'rag-chat-%@interview-me.dev',
      'fernando+%@fgtechconsultant.com',
      'romulo.arantes.e2e%@interview-me.dev',
      'linkedin-import-%@interview-me.dev',
      'linkedin-overwrite-%@interview-me.dev',
      'linkedin-analyzer-%@interview-me.dev',
      'languages-%@interview-me.dev',
      'visitor-owner-%@interview-me.dev',
      'noadmin-%@interview-me.dev',
      'iso-a-%@interview-me.dev',
      'iso-b-%@interview-me.dev',
      'chain-fp-%@interview-me.dev',
      'chain-oa-%@interview-me.dev',
      'tok-no-auth-hdr-%@interview-me.dev',
      'oauth-%@interview-me.dev',
      'qa-candidate-%@interview-me.dev',
    ];
    for (const pattern of patterns) {
      const resp = await fetch(`${baseUrl}/api/internal/test/cleanup`, {
        method: 'DELETE',
        headers: { 'X-Test-Api-Key': apiKey, 'Content-Type': 'application/json' },
        body: JSON.stringify({ emailPattern: pattern }),
      });
      if (resp.ok) {
        const r = await resp.json();
        if (r.deletedAccounts > 0) {
          console.log(`[global-teardown] Cleaned up ${r.deletedAccounts} ${pattern.split('%')[0]}* accounts`);
        }
      }
    }
  } catch (error) {
    console.warn('[global-teardown] Cleanup failed (server may be down):', error);
  }
}
