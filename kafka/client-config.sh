# Sourced by the healthcheck and the ACL job: writes an admin client config from $SP_ADMIN_PASSWORD.
cat > /tmp/admin.properties <<EOF
security.protocol=SASL_PLAINTEXT
sasl.mechanism=PLAIN
sasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username="admin" password="${SP_ADMIN_PASSWORD}";
EOF
