package com.RobinNotBad.BiliClient.event;

public final class FollowGroupsChangedEvent {
    public final long accountMid;

    public FollowGroupsChangedEvent(long accountMid) {
        this.accountMid = accountMid;
    }
}
