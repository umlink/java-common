import { useState } from "react";
import type { FormEvent } from "react";
import { ArrowRight, Eye, EyeOff, LoaderCircle, LockKeyhole, UserRound } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { InputGroup, InputGroupAddon, InputGroupButton, InputGroupInput } from "@/components/ui/input-group";
import { LoginIllustration } from "./LoginIllustration";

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
      className="mx-auto grid min-h-dvh max-w-md grid-cols-1 content-center sm:max-w-[66rem] sm:grid-cols-2
        pr-[max(1rem,env(safe-area-inset-right))] pl-[max(1rem,env(safe-area-inset-left))]
        pt-[max(.75rem,env(safe-area-inset-top))] pb-[max(.75rem,env(safe-area-inset-bottom))]"
    >
      <Card className="group/login col-span-full contents grid-cols-2 gap-0 py-0 md:[@media(height>=34rem)]:grid">
        <div className="flex items-center justify-center max-sm:landscape:hidden sm:p-4 md:p-6 md:[@media(height>=34rem)]:bg-muted">
          <LoginIllustration />
        </div>
        <div className="flex min-w-0 flex-col justify-center gap-6 px-2 py-6 sm:px-6 md:gap-9 md:px-10 md:py-16
          lg:px-18 lg:py-20 [@media(height<34rem)]:gap-3 [@media(height<34rem)]:py-0">
          <CardHeader className="px-0">
            <CardTitle>
              <h1 id="login-title" className="text-2xl font-semibold md:text-3xl">账号登录</h1>
            </CardTitle>
          </CardHeader>
          <CardContent className="px-0">
            <form aria-busy={busy} aria-describedby={error ? "login-error" : undefined} onSubmit={handleSubmit}>
              <FieldGroup className="gap-5 md:gap-6 [@media(height<34rem)]:gap-4">
                <Field className="gap-2" data-disabled={busy}>
                  <FieldLabel htmlFor="login-username">用户名</FieldLabel>
                  <InputGroup className="min-h-12">
                    <InputGroupInput
                      id="login-username"
                      name="username"
                      placeholder="请输入用户名"
                      autoComplete="username"
                      enterKeyHint="next"
                      autoCapitalize="none"
                      spellCheck={false}
                      className="min-h-11"
                      disabled={busy}
                      required
                    />
                    <InputGroupAddon className="pl-4">
                      <UserRound aria-hidden="true" />
                    </InputGroupAddon>
                  </InputGroup>
                </Field>
                <Field className="gap-2" data-disabled={busy}>
                  <FieldLabel htmlFor="login-password">密码</FieldLabel>
                  <InputGroup className="min-h-12">
                    <InputGroupInput
                      id="login-password"
                      name="password"
                      type={showPassword ? "text" : "password"}
                      placeholder="请输入密码"
                      autoComplete="current-password"
                      autoCapitalize="none"
                      spellCheck={false}
                      enterKeyHint="go"
                      className="min-h-11"
                      disabled={busy}
                      required
                    />
                    <InputGroupAddon className="pl-4">
                      <LockKeyhole aria-hidden="true" />
                    </InputGroupAddon>
                    <InputGroupAddon align="inline-end" className="py-0">
                      <InputGroupButton
                        type="button"
                        size="icon-sm"
                        className="size-11"
                        aria-label={showPassword ? "隐藏密码" : "显示密码"}
                        aria-controls="login-password"
                        disabled={busy}
                        onClick={() => setShowPassword(value => !value)}
                      >
                        {showPassword ? <EyeOff aria-hidden="true" /> : <Eye aria-hidden="true" />}
                      </InputGroupButton>
                    </InputGroupAddon>
                  </InputGroup>
                </Field>
              </FieldGroup>
              <div className="flex min-h-10 items-center py-1.5 [@media(height<34rem)]:min-h-8">
                {error && <FieldError id="login-error">{error}</FieldError>}
              </div>
              <Button className="min-h-12 w-full" type="submit" disabled={busy}>
                {busy ? "登录中…" : "登录"}
                {busy
                  ? <LoaderCircle data-icon="inline-end" aria-hidden="true" className="motion-safe:animate-spin" />
                  : <ArrowRight data-icon="inline-end" aria-hidden="true" />}
              </Button>
            </form>
          </CardContent>
        </div>
      </Card>
    </main>
  );
}
