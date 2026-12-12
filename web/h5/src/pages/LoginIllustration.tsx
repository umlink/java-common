export function LoginIllustration() {
  return (
    <svg
      aria-hidden="true"
      viewBox="0 0 480 360"
      className="h-[min(24svh,13rem)] max-w-full sm:h-auto sm:max-h-[70svh] sm:w-full"
      fill="currentColor"
      stroke="currentColor"
      strokeWidth="4"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      {/* Conversation */}
      <path
        className="fill-card"
        d="M305 75c-2-25 22-44 57-46 34-2 62 13 64 38 2 26-25 46-60 46-6 0-12 0-18-2l-28 15 6-24c-12-6-20-15-21-27Z"
      />
      <g stroke="none">
        <circle cx="342" cy="73" r="6" />
        <circle cx="365" cy="71" r="6" />
        <circle cx="388" cy="69" r="6" />
        <path d="M71 112q3 21 19 23-16 3-19 22-4-19-20-22 16-2 20-23Zm331 24q3 15 15 17-12 2-15 17-2-15-15-17 13-2 15-17Z" />
      </g>
      <path d="m91 92-16-9m27-5-7-17m246 109v15m-7-8h14" />

      {/* Tail, body and ears */}
      <path
        d="M163 304c-50 21-108-1-121-44-8-28 3-56 23-61 16-4 25 11 16 24-10 16-6 33 9 44 18 13 41 9 58 4Z"
      />
      <path
        d="M103 303c-2-36 12-72 34-96-27-17-33-51-17-85l-1-57q0-9 8-5l50 25q26-7 53-4l39-38q7-6 9 3l10 67c25 30 22 72-13 96 19 25 29 62 23 99-25 11-172 16-195-5Z"
      />
      <g className="stroke-card" fill="none" strokeWidth="3">
        <path d="m137 96-1-17 16 10m103-6 12-13 3 19M47 232q12 6 26 4m-22 17q10 3 23-2" />
        <path d="M153 176l-22 1m23 10-19 5m145-31 14-3m-14 13 14 2" />
      </g>
      <path d="m110 171-24-6m25 18-27 5m219-37 20-7m-19 19 23 2" fill="none" strokeWidth="3" />

      {/* Closed lids sit behind the open eyes. */}
      <g transform="rotate(-6 216 156)">
        <path className="stroke-card" fill="none" d="M175 148q14 15 29 0m26 0q15 15 29 0" />
        <g className="group-has-[#login-password:is(:focus,[type=text])]/login:hidden" stroke="none">
          <ellipse className="fill-card" cx="190" cy="146" rx="23" ry="26" />
          <ellipse className="fill-card" cx="245" cy="146" rx="23" ry="26" />
          <ellipse cx="198" cy="150" rx="10" ry="14" />
          <ellipse cx="253" cy="150" rx="10" ry="14" />
        </g>
        <path className="fill-card stroke-card" strokeWidth="3" d="m213 174 5 4 5-4Z" />
        <path className="stroke-card" fill="none" strokeWidth="3" d="M205 184q8 8 13-6 6 14 14 6" />
      </g>

      {/* Laptop and paw */}
      <path className="fill-card" d="M169 302h215v5q0 10-13 10H182q-13 0-13-10Z" />
      <path className="fill-card" d="m226 302 25-88q2-8 11-8h148q10 0 7 10l-25 86Z" />
      <path stroke="none" d="M324 230q1 20 21 23-22 3-29 23-1-20-21-23 22-3 29-23Zm23 0q0 9 9 10-10 1-13 10 0-9-9-10 10-1 13-10Z" />
      <path d="M142 246q14 17 37 20c27 3 36 14 35 27q0 9-10 9h-36q-16 0-29-10" className="stroke-card" />
      <path className="stroke-card" fill="none" strokeWidth="3" d="M197 287q6 4 5 14m-19-12q5 3 5 12" />
      <path d="M45 317h13m16 0h343m12 0h10" />
    </svg>
  );
}
