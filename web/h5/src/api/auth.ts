import { AUTH_BASE } from "../constants/chat.ts";
import { object, string } from "./decode.ts";
import { jsonResponse, postJson } from "./http.ts";

export interface AuthSession {
  userId: string;
  accessToken: string;
}
const authSession = (value: unknown): AuthSession => {
  const x = object(value);
  return { userId: string(x.userId), accessToken: string(x.accessToken) };
};

export const login = async (username: string, password: string, signal?: AbortSignal) =>
  jsonResponse(await postJson(AUTH_BASE + "/login", { username, password }, signal), authSession);
export const restoreSession = async (signal?: AbortSignal) =>
  jsonResponse(await postJson(AUTH_BASE + "/session", {}, signal), authSession);
export const logout = async () =>
  jsonResponse(await postJson(AUTH_BASE + "/logout", {}), () => undefined);
