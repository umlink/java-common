import { useState } from "react";
import type { FormEvent } from "react";
import { Eye, EyeOff } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { InputGroup, InputGroupAddon, InputGroupButton, InputGroupInput } from "@/components/ui/input-group";

interface LoginPageProps {
  onLogin: (username: string, password: string) => void;
  busy: boolean;
  error: string | null;
}

export function LoginPage({ onLogin, busy, error }: LoginPageProps) {
  const [showPassword, setShowPassword] = useState(false);

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;

    const values = new FormData(event.currentTarget);
    const username = values.get("username");
    const password = values.get("password");
    if (typeof username === "string" && typeof password === "string") {
      setShowPassword(false);
      onLogin(username, password);
    }
  }

  return (
    <main
      aria-labelledby="login-title"
      className="flex min-h-dvh items-center justify-center
        pr-[max(1.5rem,env(safe-area-inset-right))] pl-[max(1.5rem,env(safe-area-inset-left))]
        pt-[max(1.5rem,env(safe-area-inset-top))] pb-[max(1.5rem,env(safe-area-inset-bottom))]"
    >
      <Card className="w-full max-w-sm">
        <CardHeader>
          <CardTitle><h1 id="login-title">登录</h1></CardTitle>
        </CardHeader>
        <CardContent>
          <form aria-busy={busy} aria-describedby={error ? "login-error" : undefined} onSubmit={handleSubmit}>
            <FieldGroup>
              <Field>
                <FieldLabel htmlFor="login-username">用户名</FieldLabel>
                <Input
                  id="login-username"
                  name="username"
                  autoComplete="username"
                  enterKeyHint="next"
                  autoCapitalize="none"
                  spellCheck={false}
                  className="min-h-11"
                  disabled={busy}
                  required
                />
              </Field>
              <Field>
                <FieldLabel htmlFor="login-password">密码</FieldLabel>
                <InputGroup className="min-h-11">
                  <InputGroupInput
                    id="login-password"
                    name="password"
                    type={showPassword ? "text" : "password"}
                    autoComplete="current-password"
                    autoCapitalize="none"
                    spellCheck={false}
                    enterKeyHint="go"
                    className="min-h-11"
                    disabled={busy}
                    required
                  />
                  <InputGroupAddon align="inline-end" className="py-0">
                    <InputGroupButton type="button" size="icon-sm" className="size-11"
                      aria-label={showPassword ? "隐藏密码" : "显示密码"}
                      aria-controls="login-password" disabled={busy}
                      onClick={() => setShowPassword(value => !value)}>
                      {showPassword ? <EyeOff aria-hidden="true" /> : <Eye aria-hidden="true" />}
                    </InputGroupButton>
                  </InputGroupAddon>
                </InputGroup>
              </Field>
              {error && <FieldError id="login-error">{error}</FieldError>}
              <Field>
                <Button className="min-h-11" type="submit" disabled={busy}>{busy ? "登录中…" : "登录"}</Button>
              </Field>
            </FieldGroup>
          </form>
        </CardContent>
      </Card>
    </main>
  );
}
