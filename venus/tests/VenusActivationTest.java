package io.github.wificalling.simcontrol;

public class VenusActivationTest {
    public static void main(String[] args) {
        for (int sub : new int[]{1, 2, 7}) {
            VenusActivation reopen = VenusActivation.select(true, 1, sub, -1, true, false);
            assert reopen.checkCountry && reopen.syncSim && reopen.temporaryDns;
            assert VenusActivation.select(true, 1, sub, -1, true, true) == VenusActivation.BASIC;
            assert VenusActivation.select(true, 1, sub, -1, false, false) == VenusActivation.BASIC;
            assert VenusActivation.select(true, 1, sub, 4, true, false) == VenusActivation.BASIC;
            assert VenusActivation.select(false, 1, sub, -1, true, false) == VenusActivation.BASIC;
            assert VenusActivation.select(true, 3, sub, 4, false, false) == VenusActivation.BASIC;
            assert VenusActivation.sameSubscription(sub, sub, "A", "A");
            assert !VenusActivation.sameSubscription(sub, sub, "A", "B");
            assert !VenusActivation.sameSubscription(sub, sub+1, "A", "A");
            assert !VenusActivation.sameSubscription(sub, -1, "A", "");
        }
        assert VenusActivation.canRetry(true, 2, false, false);
        assert !VenusActivation.canRetry(false, 2, false, false);
        assert !VenusActivation.canRetry(true, 2, true, false);
        assert !VenusActivation.canRetry(true, 2, false, true);
        for(int state : new int[]{-1, 0, 1, 3, Integer.MAX_VALUE})
            assert !VenusActivation.canRetry(true, state, false, false);
        assert !VenusActivation.READ_ONLY.syncSim && !VenusActivation.READ_ONLY.temporaryDns;
        assert VenusActivation.SYNC.syncSim && !VenusActivation.SYNC.temporaryDns;
        assert !VenusActivation.sameSubscription(-1, -1, "", "");
        for(int mask=0;mask<128;mask++){
            boolean resume=VenusActivation.canResume((mask&1)!=0,(mask&2)!=0,(mask&4)!=0,
                    (mask&8)!=0,(mask&16)!=0,(mask&32)!=0,(mask&64)!=0);
            assert resume==(mask==63);
        }
    }
}
