export default function Home() {
  return (
    <div className="flex flex-1 flex-col">
      <header className="border-b border-black/10 dark:border-white/15">
        <div className="mx-auto w-full max-w-5xl px-4 py-4 sm:px-6">
          <span className="text-lg font-semibold tracking-tight">TixRush</span>
        </div>
      </header>

      <main className="flex flex-1 items-center">
        <section
          aria-labelledby="hero-heading"
          className="mx-auto w-full max-w-5xl px-4 py-20 sm:px-6 sm:py-28"
        >
          <p className="text-sm font-medium uppercase tracking-widest text-zinc-600 dark:text-zinc-400">
            High-demand ticketing &amp; flash-sale reservations
          </p>
          <h1
            id="hero-heading"
            className="mt-4 text-5xl font-bold tracking-tight sm:text-7xl"
          >
            TixRush
          </h1>
          <p className="mt-6 max-w-2xl text-2xl font-medium text-zinc-800 sm:text-3xl dark:text-zinc-200">
            Beat the rush. Secure your spot.
          </p>
          <p className="mt-6 max-w-2xl text-base leading-7 text-zinc-600 dark:text-zinc-400">
            A platform for fair, reliable reservations when many people compete
            for a limited number of tickets or products.
          </p>
          <p className="mt-10 inline-block rounded-md border border-black/10 px-3 py-2 text-sm text-zinc-700 dark:border-white/15 dark:text-zinc-300">
            In development. Ticket sales are not available yet.
          </p>
        </section>
      </main>

      <footer className="border-t border-black/10 dark:border-white/15">
        <div className="mx-auto w-full max-w-5xl px-4 py-6 text-sm text-zinc-600 sm:px-6 dark:text-zinc-400">
          TixRush: a software engineering portfolio project.
        </div>
      </footer>
    </div>
  );
}
