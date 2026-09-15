# Connect your Android companion

Connect your Android companion to a reachable, authenticated endpoint, then add that connection in ChatGPT. The companion supplies phone controls and an outbound connection; the model runs in your ChatGPT session.

The [gateway documentation](../../../../gateway/README.md) provides a completely local mock-phone/OAuth test path. Those checks do not require ChatGPT, an Android device, a public domain or Cloudflare account access.

To connect your phone:

1. Build and install the [Android companion](../../../../docs/android-build.md), then enable the Android permissions needed for your task.
2. Choose a reachable endpoint you operate. An operator-configured gateway uses your own stable HTTPS `/mcp` URL and an enrollment ticket for your phone. Alternatively, the native companion can expose its direct authenticated HTTPS endpoint. Hosted ChatGPT cannot reach your phone's loopback/LAN address merely because you are using the mobile app.
3. Follow the [ChatGPT plugin connection instructions](https://developers.openai.com/plugins/deploy/connect-chatgpt) for your account. Select OAuth and enter your server URL. Custom connection availability depends on the host, account and workspace policy.
4. Complete the OAuth request and approve the matching code and validated callback destination in the companion. The tested gateway flow returned to the original browser automatically. A lost or expired authorization should start a new flow; it must not replay a consumed approval.
5. In a fresh mobile Work task, select your connected integration and ask it to read the screen. This worked in my same-phone tests. Start with a simple task on your setup; voice remains untested.

An APK update that preserves application data also preserves the installation's gateway credential and OAuth binding. It does not preserve a temporary tunnel hostname: with the operator-configured gateway, update only that private phone route while retaining the gateway origin, device identity and auth storage. A direct phone-URL connection may require reconnection after hostname rotation. Managed automatic tunnel provisioning exists as mock-tested source, not a verified hosted service.

The unbound plugin adds an operating skill; installing it alone does not connect a phone. A desktop-local marketplace entry does not install it into mobile ChatGPT. General plugin surfaces are described in the [official plugin documentation](https://learn.chatgpt.com/docs/plugins).

Keep bearer tokens, enrollment proofs and OAuth codes out of chat and source control. The companion can stop the native server and revoke native/gateway clients. The separate experimental browser viewer has its own expiring operator secret, so revoke that access separately if enabled.
