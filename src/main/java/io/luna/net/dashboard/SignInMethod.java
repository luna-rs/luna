package io.luna.net.dashboard;

import com.google.gson.annotations.SerializedName;

/**
 * How somebody proved who they are to the dashboard.
 *
 * @author cbartram
 */
enum SignInMethod {

    /**
     * Entered the dashboard's token in the sign in form, which started a session.
     */
    @SerializedName("token")
    TOKEN,

    /**
     * Sends the dashboard's token with every request, without a session.
     */
    @SerializedName("bearer")
    BEARER
}
