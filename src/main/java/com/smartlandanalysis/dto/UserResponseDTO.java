// =======================
// UserResponseDTO.java
// =======================
package com.smartlandanalysis.dto;

public class UserResponseDTO {

    private final Long   id;
    private final String name;
    private final String email;
    private final String role;
    private final String token;
    private final long   expiresIn;

    public UserResponseDTO(Long id, String name, String email, String role) {
        this(id, name, email, role, null, 0L);
    }

    public UserResponseDTO(Long id, String name, String email, String role, String token, long expiresIn) {
        this.id    = id;
        this.name  = name;
        this.email = email;
        this.role  = role;
        this.token = token;
        this.expiresIn = expiresIn;
    }

    public Long   getId()      { return id; }
    public String getName()    { return name; }
    public String getEmail()   { return email; }
    public String getRole()    { return role; }
    public String getToken()   { return token; }
    public long   getExpiresIn() { return expiresIn; }
}
