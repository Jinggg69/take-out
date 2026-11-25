
// Vite injects the validated origin. Standalone Node integration tests use the local server.
export const baseUrl = typeof __MINIAPP_API_ORIGIN__ === 'undefined' ? 'http://localhost:8080' : __MINIAPP_API_ORIGIN__
