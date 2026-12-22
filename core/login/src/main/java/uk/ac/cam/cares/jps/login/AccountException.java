package uk.ac.cam.cares.jps.login;

public class AccountException extends Exception{
    public static String LOGIN_FAILURE = "Login failure";
    public static String CONNECTION_ERROR = "Connection error";
    public static String SKEW_SYSTEM_CLOCK = "Skew system clock";
    public static String SESSION_EXPIRED = "Token expired";

    /** True only when the user really has to log in again (not for network or server errors). */
    public static boolean isSessionExpired(Throwable error) {
        return error instanceof AccountException && SESSION_EXPIRED.equals(error.getMessage());
    }
    public static String NO_UER_INFO_RETRIEVED = "No user info retrieved";
    // Login itself worked, but the Keycloak account has not been given the "approved" role yet
    public static String NOT_APPROVED = "Account not approved";

    public AccountException(String message) {
        super(message);
    }
}