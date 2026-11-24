export const metadata = { title: "Privacy policy" };
export default function Privacy() {
  return (
    <main id="main" className="prose mx-auto max-w-2xl px-4 py-16 text-sm leading-6">
      <h1 className="mb-4 text-2xl font-semibold">Privacy policy</h1>
      <p>Pulse stores the account details you provide (name, email), the monitors you configure and the results of the checks we run. Secrets such as request headers and webhook URLs are encrypted at rest.</p>
      <p className="mt-3">We use this data only to operate the service. We do not sell personal data. You can delete your account at any time from Settings, which removes your personal data and any organizations you solely own.</p>
      <p className="mt-3">Replace this placeholder with a policy reviewed for your jurisdiction before launch.</p>
    </main>
  );
}
