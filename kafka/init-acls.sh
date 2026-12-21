# One-shot job: gives each service only the Kafka permissions it needs. Services start after it succeeds.
set -e
. /kafka/client-config.sh
acl() { /opt/kafka/bin/kafka-acls.sh --bootstrap-server kafka:9092 --command-config /tmp/admin.properties --add "$@"; }

# Topic administration (the services declare their own topics) needs these on the topic; no one gets cluster control.
ADMINISH="--operation Describe --operation DescribeConfigs --operation Create --operation Alter"

# Publishers: only their own topic.
acl --allow-principal User:svc_payment --operation Write $ADMINISH --topic payments.events
acl --allow-principal User:svc_user    --operation Write $ADMINISH --topic account.events
acl --allow-principal User:svc_auth    --operation Write $ADMINISH --topic account.events

# notification-service: reads both event topics (declares account.events), parks poison messages on the DLTs, owns its group.
acl --allow-principal User:svc_notification --operation Read --operation Describe --topic payments.events
acl --allow-principal User:svc_notification --operation Read $ADMINISH --topic account.events
acl --allow-principal User:svc_notification --operation Write --operation Read $ADMINISH --topic payments.events.DLT --topic account.events.DLT
acl --allow-principal User:svc_notification --operation Read --group notification-service

# Clients ask the cluster who the brokers are.
for p in svc_payment svc_user svc_auth svc_notification; do
  acl --allow-principal User:$p --operation Describe --cluster
done
echo "Kafka ACLs applied."
