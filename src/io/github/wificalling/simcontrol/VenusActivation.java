package io.github.wificalling.simcontrol;

/** Options for one activation. A restore or retry never changes the next request. */
final class VenusActivation {
    static final VenusActivation BASIC = new VenusActivation(false, false, false);
    static final VenusActivation READ_ONLY = new VenusActivation(true, false, false);
    static final VenusActivation SYNC = new VenusActivation(true, true, false);
    static final VenusActivation REOPEN = new VenusActivation(true, true, true);
    final boolean checkCountry, syncSim, temporaryDns;

    private VenusActivation(boolean check, boolean sync, boolean dns) {
        checkCountry = check;
        syncSim = sync;
        temporaryDns = dns;
    }

    static VenusActivation select(boolean supported, int mask, int firstSub, int secondSub,
                                  boolean secondAbsent, boolean automatic) {
        return supported && mask == 1 && firstSub >= 0 && secondSub < 0 && secondAbsent && !automatic
                ? REOPEN : BASIC;
    }

    static boolean canRetry(boolean fresh, int imsState, boolean registered, boolean voice) {
        return fresh && imsState == 2 && !registered && !voice;
    }

    static boolean canResume(boolean follow, boolean requested, boolean controlled,
                             boolean single, boolean ready, boolean offline, boolean protectedNow) {
        return follow && requested && controlled && single && ready && offline && !protectedNow;
    }

    static boolean sameSubscription(int initial, int current, String identity, String live) {
        return initial >= 0 && initial == current && identity != null && !identity.isEmpty()
                && identity.equals(live);
    }
}
