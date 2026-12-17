package org.biologer.biologer.network.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class UserUpdateRequest {

    @JsonProperty("email")
    private final String email;

    @JsonProperty("password")
    private final String password;

    private UserUpdateRequest(String email, String password) {
        this.email = email;
        this.password = password;
    }

    public static UserUpdateRequest forEmail(String email) {
        return new UserUpdateRequest(email, null);
    }

    public static UserUpdateRequest forPassword(String password) {
        return new UserUpdateRequest(null, password);
    }

    public String getEmail() {
        return email;
    }

    public String getPassword() {
        return password;
    }
}
