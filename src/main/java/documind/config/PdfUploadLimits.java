package documind.config;

public final class PdfUploadLimits {

    public static final int MAX_MIB = 50;

    public static final long MAX_BYTES =
            MAX_MIB * 1024L * 1024L;

    public static final String LABEL =
            MAX_MIB + " MB";

    private PdfUploadLimits() {
    }
}
