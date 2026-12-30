# RikkaHub embedded Web UI

## Android packaging

Run these commands from the repository root. Debug and release use the checked-in snapshot in `web/web/src/main/resources/static/` by default.

- `./gradlew :web:prepareWebResources -PwebUiSource=build` builds from `web-ui/` in an isolated directory using pnpm and its offline store. Populate the store first with `pnpm install --frozen-lockfile` in `web-ui/`. If you just added pnpm to `PATH`, use `--no-daemon` for this run.
- `-PwebUiSource=local` selects the debug-only `web/src/main/resources/static/` written by `pnpm run build`.
- `./gradlew :web:prepareReleaseWebResources` validates the checked-in source and bundle fingerprints, including lazy-loaded assets. Release always uses the snapshot, even with `-x :web:buildWebUi`.

For a snapshot update, run `pnpm run typecheck` in `web-ui/`, build with the first command, then review and sync `web/build/webUi/client/` into the snapshot, removing obsolete chunks. Update the source digest, manifest name and bundle digest together in `web/build.gradle.kts` and rerun release validation. The digest algorithm is documented in `PrepareWebResources.fingerprint`.

A modern, production-ready template for building full-stack React applications using React Router.

[![Open in StackBlitz](https://developer.stackblitz.com/img/open_in_stackblitz.svg)](https://stackblitz.com/github/remix-run/react-router-templates/tree/main/default)

## Features

- 🚀 Server-side rendering
- ⚡️ Hot Module Replacement (HMR)
- 📦 Asset bundling and optimization
- 🔄 Data loading and mutations
- 🔒 TypeScript by default
- 🎉 TailwindCSS for styling
- 📖 [React Router docs](https://reactrouter.com/)

## Getting Started

### Installation

Install the dependencies:

```bash
npm install
```

### Development

Start the development server with HMR:

```bash
npm run dev
```

Your application will be available at `http://localhost:5173`.

## Building for Production

Create a production build:

```bash
npm run build
```

## Deployment

### Docker Deployment

To build and run using Docker:

```bash
docker build -t my-app .

# Run the container
docker run -p 3000:3000 my-app
```

The containerized application can be deployed to any platform that supports Docker, including:

- AWS ECS
- Google Cloud Run
- Azure Container Apps
- Digital Ocean App Platform
- Fly.io
- Railway

### DIY Deployment

If you're familiar with deploying Node applications, the built-in app server is production-ready.

Make sure to deploy the output of `npm run build`

```
├── package.json
├── package-lock.json (or pnpm-lock.yaml, or bun.lockb)
├── build/
│   ├── client/    # Static assets
│   └── server/    # Server-side code
```

## Styling

This template comes with [Tailwind CSS](https://tailwindcss.com/) already configured for a simple default starting
experience. You can use whatever CSS framework you prefer.

---

Built with ❤️ using React Router.
