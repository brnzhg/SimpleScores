import { type Effect, ManagedRuntime } from "effect"
import { currentToken } from "./auth"
import { Drive } from "./drive"

const runtime = ManagedRuntime.make(Drive.layer(currentToken))

/** Runs an effect that uses Drive. Rejects with the effect's own error. */
export const run = <A, E>(effect: Effect.Effect<A, E, Drive>): Promise<A> => runtime.runPromise(effect)

export const needsSignIn = (error: unknown) => (error as { _tag?: string } | undefined)?._tag === "SignInNeeded"

export const messageOf = (error: unknown) =>
  needsSignIn(error) ? "Your Google session has run out. Reconnect to carry on." :
  error instanceof Error && error.message ? error.message : "Something went wrong."
