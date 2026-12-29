package com.saicmotor.common;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * Exact Parcelable mirror of SAIC's `com.saicmotor.common.CommandParcelable`
 * sent to `com.saicmotor.radio.service.RadioService` via startService("command").
 */
public final class CommandParcelable implements Parcelable {
    private int mEvent = -1;
    private String mPackage = "";
    private int mTargetType = -1;
    private int mTargetState = -1;
    private Bundle mCommandParam = new Bundle();

    public CommandParcelable() {}

    protected CommandParcelable(Parcel in) {
        mEvent = in.readInt();
        mPackage = in.readString();
        mTargetType = in.readInt();
        mTargetState = in.readInt();
        mCommandParam = in.readBundle(getClass().getClassLoader());
    }

    public int getEvent() { return mEvent; }
    public String getTargetPackage() { return mPackage; }
    public int getTargetType() { return mTargetType; }
    public int getTargetState() { return mTargetState; }
    public Bundle getCommandParam() { return mCommandParam; }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeInt(mEvent);
        dest.writeString(mPackage);
        dest.writeInt(mTargetType);
        dest.writeInt(mTargetState);
        dest.writeBundle(mCommandParam);
    }

    @Override
    public int describeContents() { return 0; }

    public static final Creator<CommandParcelable> CREATOR = new Creator<CommandParcelable>() {
        @Override public CommandParcelable createFromParcel(Parcel in) { return new CommandParcelable(in); }
        @Override public CommandParcelable[] newArray(int size) { return new CommandParcelable[size]; }
    };

    @Override
    public String toString() {
        return "CommandParcelable{mEvent=0x" + Integer.toHexString(mEvent)
                + ", mPackage='" + mPackage + "', mTargetType=" + mTargetType
                + ", mTargetState=" + mTargetState + "}";
    }
}
