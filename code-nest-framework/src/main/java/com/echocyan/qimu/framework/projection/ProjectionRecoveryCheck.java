package com.echocyan.qimu.framework.projection;

/** Called while the maintenance transaction exclusively owns the projection control row. */
public interface ProjectionRecoveryCheck {
    void checkBeforeRebuild();
}
