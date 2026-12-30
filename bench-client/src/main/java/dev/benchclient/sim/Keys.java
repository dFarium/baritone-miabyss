package dev.benchclient.sim;

/** Las teclas de movimiento de un tick. */
public record Keys(boolean forward, boolean back, boolean left, boolean right, boolean jump, boolean sprint) {
	public static final Keys NONE = new Keys(false, false, false, false, false, false);

	float forwardImpulse() {
		return forward == back ? 0 : forward ? 1 : -1;
	}

	float leftImpulse() {
		return left == right ? 0 : left ? 1 : -1;
	}
}
