package android.hardware.radio;

public final class RadioDabInfo {
    private RadioDabInfo() {
        throw new RuntimeException("Stub!");
    }

    public static class MainInfo {
        public int getFrequency() { throw new RuntimeException("Stub!"); }
        public int getEnsembleId() { throw new RuntimeException("Stub!"); }
        public long getServiceId() { throw new RuntimeException("Stub!"); }
        public int getPty() { throw new RuntimeException("Stub!"); }
    }

    public static class StationListInfo {
        public int getListNum() { throw new RuntimeException("Stub!"); }
        public StationInfo[] getStationListInfo() { throw new RuntimeException("Stub!"); }
    }

    public static class StationInfo {
        public int getFrequencyIndex() { throw new RuntimeException("Stub!"); }
        public long getServiceId() { throw new RuntimeException("Stub!"); }
        public int getEnsembleId() { throw new RuntimeException("Stub!"); }
        public int getPty() { throw new RuntimeException("Stub!"); }
        public char[] getServiceName() { throw new RuntimeException("Stub!"); }
        public char[] getEnsembleName() { throw new RuntimeException("Stub!"); }
    }

    public static class ServiceLogoInfo {
        public byte[] getBuffer() { throw new RuntimeException("Stub!"); }
    }

    public static class LogoInfo {
        public String getLogoType() { throw new RuntimeException("Stub!"); }
        public String getLogoUrl() { throw new RuntimeException("Stub!"); }
    }

    public static class ServiceInformation {
        public int getFrequency() { throw new RuntimeException("Stub!"); }
        public int getEnsembleId() { throw new RuntimeException("Stub!"); }
        public int getServiceId() { throw new RuntimeException("Stub!"); }
        public LogoInfo[] getLogoInfos() { throw new RuntimeException("Stub!"); }
    }

    public static class ServiceInformationList {
        public ServiceInformation[] getServiceInformationList() { throw new RuntimeException("Stub!"); }
    }

    public static class AnnouncementInfo {
        public AnnouncementInfo(boolean specialEvent, boolean eventAnnouncement, boolean areaWeatherFlash,
                                boolean newsFlash, boolean warning, boolean transportFlash,
                                boolean roadTrafficFlash, boolean alarm, boolean programmeInformation,
                                boolean sportReport, boolean financialReport) {
            throw new RuntimeException("Stub!");
        }
    }

    public static class AnnouncementStatusInfo {
        public boolean getAlarm() { throw new RuntimeException("Stub!"); }
        public boolean getAreaWeatherFlash() { throw new RuntimeException("Stub!"); }
        public boolean getEventAnnouncement() { throw new RuntimeException("Stub!"); }
        public boolean getFinancialReport() { throw new RuntimeException("Stub!"); }
        public boolean getNewsFlash() { throw new RuntimeException("Stub!"); }
        public boolean getProgrammeInfomation() { throw new RuntimeException("Stub!"); }
        public boolean getRoadTrafficFlash() { throw new RuntimeException("Stub!"); }
        public boolean getSpecialEvent() { throw new RuntimeException("Stub!"); }
        public boolean getSportReport() { throw new RuntimeException("Stub!"); }
        public boolean getTransportFlash() { throw new RuntimeException("Stub!"); }
        public boolean getWarning() { throw new RuntimeException("Stub!"); }
        public char[] getServiceLabel() { throw new RuntimeException("Stub!"); }
        public char[] getServiceShortFlag() { throw new RuntimeException("Stub!"); }
    }

    public static class DLPlusInfo {
    }

    public static class CTInfo {
    }

    public static class EPGInfo {
        public long getServiceID() { throw new RuntimeException("Stub!"); }
        public long getmEnsembleID() { throw new RuntimeException("Stub!"); }
        public String getProgrammeName() { throw new RuntimeException("Stub!"); }
        public String getTime() { throw new RuntimeException("Stub!"); }
    }
}
