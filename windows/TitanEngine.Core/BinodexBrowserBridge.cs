using System.Collections.Concurrent;
using System.Net;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;

namespace TitanEngine.Core;

public sealed class BinodexBrowserBridge : IAsyncDisposable
{
    private const int Port = 47839;
    private readonly HttpListener _listener = new();
    private readonly CancellationTokenSource _cancellation = new();
    private readonly ConcurrentDictionary<string, CdpTarget> _targets = new();
    private readonly ConcurrentQueue<JsonElement> _actions = new();
    private readonly TimeSpan _pollInterval = TimeSpan.FromSeconds(2);
    private Task? _serverTask;
    private Task? _discoveryTask;

    public bool IsListening { get; private set; }
    public event EventHandler<BinodexObservedData>? ObservedData;
    public event EventHandler<BinodexTabState>? TabStateChanged;
    public event EventHandler<string>? StatusChanged;
    public event EventHandler<BinodexTradeConfirmation>? TradeConfirmation;

    public BinodexBrowserBridge()
    {
        _listener.Prefixes.Add($"http://127.0.0.1:{Port}/");
    }

    public async Task StartAsync()
    {
        try
        {
            _listener.Start();
            IsListening = true;
            _serverTask = ServeAsync(_cancellation.Token);
            _discoveryTask = DiscoverCdpTargetsAsync(_cancellation.Token);
            StatusChanged?.Invoke(this, "ОЖИДАНИЕ BINODEX");
        }
        catch (HttpListenerException ex)
        {
            IsListening = false;
            StatusChanged?.Invoke(this, $"ЛОКАЛЬНЫЙ МОСТ НЕ ДОСТУПЕН: {ex.Message}");
        }

        await Task.CompletedTask;
    }

    public void QueueAction(string direction)
    {
        if (direction is not ("BUY" or "SELL"))
            throw new ArgumentOutOfRangeException(nameof(direction));
        var action = JsonSerializer.SerializeToElement(new
        {
            id = Guid.NewGuid().ToString("N"),
            direction,
            createdAt = DateTimeOffset.UtcNow
        });
        _actions.Enqueue(action);
    }

    private async Task ServeAsync(CancellationToken cancellationToken)
    {
        while (!cancellationToken.IsCancellationRequested)
        {
            HttpListenerContext context;
            try
            {
                context = await _listener.GetContextAsync().WaitAsync(cancellationToken);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (HttpListenerException)
            {
                break;
            }
            _ = HandleRequestAsync(context);
        }
    }

    private async Task HandleRequestAsync(HttpListenerContext context)
    {
        context.Response.Headers.Add("Access-Control-Allow-Origin", "chrome-extension://*");
        context.Response.Headers.Add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        context.Response.Headers.Add("Access-Control-Allow-Headers", "Content-Type");

        try
        {
            var request = context.Request;
            if (request.HttpMethod == "OPTIONS")
            {
                context.Response.StatusCode = 204;
                return;
            }
            if (request.HttpMethod == "GET" && request.Url?.AbsolutePath == "/health")
            {
                await WriteJsonAsync(context, new { listening = IsListening, port = Port });
                return;
            }
            if (request.HttpMethod == "POST" && request.Url?.AbsolutePath == "/binodex/events")
            {
                using var reader = new StreamReader(request.InputStream);
                var json = await reader.ReadToEndAsync();
                ProcessExtensionEvent(json);
                context.Response.StatusCode = 204;
                return;
            }
            if (request.HttpMethod == "GET" && request.Url?.AbsolutePath == "/binodex/actions")
            {
                if (_actions.TryDequeue(out var action))
                    await WriteJsonAsync(context, action);
                else
                    await WriteJsonAsync(context, new { action = (string?)null });
                return;
            }
            context.Response.StatusCode = 404;
        }
        catch (Exception ex)
        {
            context.Response.StatusCode = 500;
            await WriteTextAsync(context, ex.Message);
        }
        finally
        {
            context.Response.Close();
        }
    }

    private void ProcessExtensionEvent(string json)
    {
        try
        {
            using var document = JsonDocument.Parse(json);
            var root = document.RootElement;
            var type = root.TryGetProperty("type", out var typeProperty)
                ? typeProperty.GetString()
                : null;
            var url = root.TryGetProperty("url", out var urlProperty)
                ? urlProperty.GetString() ?? ""
                : "";
            var title = root.TryGetProperty("title", out var titleProperty)
                ? titleProperty.GetString() ?? ""
                : "";
            if (!IsBinodexPage(url, title))
                return;

            if (type == "tab")
            {
                var pair = root.TryGetProperty("pair", out var pairProperty)
                    ? pairProperty.GetString()
                    : null;
                var expiry = root.TryGetProperty("expirySeconds", out var expiryProperty)
                    && expiryProperty.ValueKind == JsonValueKind.Number
                        ? expiryProperty.GetInt32()
                        : (int?)null;
                var timeframe = root.TryGetProperty("timeframeSeconds", out var timeframeProperty)
                    && timeframeProperty.ValueKind == JsonValueKind.Number
                        ? timeframeProperty.GetInt32()
                        : (int?)null;
                var price = root.TryGetProperty("price", out var priceProperty)
                    && priceProperty.ValueKind == JsonValueKind.Number
                        ? priceProperty.GetDouble()
                        : (double?)null;
                var buttons = ParseButtons(root);
                TabStateChanged?.Invoke(this, new BinodexTabState(
                    url, title, pair, expiry, timeframe, price, buttons));
                StatusChanged?.Invoke(this, "BINODEX CONNECTED");
            }
            else if (type == "websocket-frame")
            {
                var payload = root.TryGetProperty("payload", out var payloadProperty)
                    ? payloadProperty.GetString() ?? ""
                    : "";
                var socketUrl = root.TryGetProperty("webSocketUrl", out var socketProperty)
                    ? socketProperty.GetString() ?? ""
                    : "";
                if (payload.Length > 0)
                    ObservedData?.Invoke(this, new BinodexObservedData(
                        socketUrl, payload, "Browser extension", DateTimeOffset.UtcNow));
            }
            else if (type == "trade-confirmation")
            {
                var actionId = root.TryGetProperty("actionId", out var actionProperty)
                    ? actionProperty.GetString() ?? ""
                    : "";
                var direction = root.TryGetProperty("direction", out var directionProperty)
                    ? directionProperty.GetString() ?? ""
                    : "";
                var ok = root.TryGetProperty("ok", out var okProperty) && okProperty.GetBoolean();
                var reason = root.TryGetProperty("reason", out var reasonProperty)
                    ? reasonProperty.GetString()
                    : null;
                TradeConfirmation?.Invoke(this, new BinodexTradeConfirmation(
                    actionId, direction, ok, reason, DateTimeOffset.UtcNow));
            }
        }
        catch (JsonException)
        {
            // Ignore malformed browser events; only verified JSON is passed to the parser.
        }
    }

    private static IReadOnlyList<BinodexBrowserButton> ParseButtons(JsonElement root)
    {
        if (!root.TryGetProperty("buttons", out var buttons) ||
            buttons.ValueKind != JsonValueKind.Array)
            return Array.Empty<BinodexBrowserButton>();

        var result = new List<BinodexBrowserButton>();
        foreach (var item in buttons.EnumerateArray())
        {
            result.Add(new BinodexBrowserButton(
                item.TryGetProperty("text", out var text) ? text.GetString() ?? "" : "",
                item.TryGetProperty("id", out var id) ? id.GetString() : null,
                item.TryGetProperty("ariaLabel", out var aria) ? aria.GetString() : null,
                item.TryGetProperty("dataAction", out var action) ? action.GetString() : null,
                item.TryGetProperty("enabled", out var enabled) && enabled.GetBoolean(),
                item.TryGetProperty("visible", out var visible) && visible.GetBoolean()));
        }
        return result;
    }

    private async Task DiscoverCdpTargetsAsync(CancellationToken cancellationToken)
    {
        while (!cancellationToken.IsCancellationRequested)
        {
            try
            {
                await DiscoverCdpTargetsOnceAsync(cancellationToken);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                // Chrome DevTools Protocol is optional; the browser extension remains available.
            }
            await Task.Delay(_pollInterval, cancellationToken);
        }
    }

    private async Task DiscoverCdpTargetsOnceAsync(CancellationToken cancellationToken)
    {
        using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(2) };
        var response = await http.GetAsync("http://127.0.0.1:9222/json/list", cancellationToken);
        response.EnsureSuccessStatusCode();
        using var document = JsonDocument.Parse(await response.Content.ReadAsStringAsync(cancellationToken));
        foreach (var target in document.RootElement.EnumerateArray())
        {
            var url = target.TryGetProperty("url", out var urlProperty)
                ? urlProperty.GetString() ?? ""
                : "";
            var title = target.TryGetProperty("title", out var titleProperty)
                ? titleProperty.GetString() ?? ""
                : "";
            var targetId = target.TryGetProperty("id", out var idProperty)
                ? idProperty.GetString() ?? ""
                : "";
            var socketUrl = target.TryGetProperty("webSocketDebuggerUrl", out var socketProperty)
                ? socketProperty.GetString() ?? ""
                : "";
            if (!IsBinodexPage(url, title) || targetId.Length == 0 || socketUrl.Length == 0)
                continue;
            if (_targets.ContainsKey(targetId))
                continue;
            var cdp = new CdpTarget(targetId, socketUrl);
            _targets[targetId] = cdp;
            _ = ObserveCdpTargetAsync(cdp, cancellationToken);
        }
    }

    private async Task ObserveCdpTargetAsync(CdpTarget target, CancellationToken cancellationToken)
    {
        using var socket = new ClientWebSocket();
        try
        {
            await socket.ConnectAsync(new Uri(target.WebSocketUrl), cancellationToken);
            await SendCdpAsync(socket, target, "Network.enable", new { });
            await ReceiveCdpAsync(socket, target, cancellationToken);
        }
        catch
        {
            _targets.TryRemove(target.Id, out _);
        }
    }

    private static async Task SendCdpAsync(ClientWebSocket socket, CdpTarget target,
        string method, object parameters)
    {
        var message = JsonSerializer.Serialize(new
        {
            id = ++target.NextId,
            method,
            @params = parameters
        });
        await socket.SendAsync(Encoding.UTF8.GetBytes(message),
            WebSocketMessageType.Text, true, CancellationToken.None);
    }

    private async Task ReceiveCdpAsync(ClientWebSocket socket, CdpTarget target,
        CancellationToken cancellationToken)
    {
        var buffer = new byte[64 * 1024];
        while (socket.State == WebSocketState.Open &&
               !cancellationToken.IsCancellationRequested)
        {
            using var stream = new MemoryStream();
            WebSocketReceiveResult result;
            do
            {
                result = await socket.ReceiveAsync(buffer, cancellationToken);
                stream.Write(buffer, 0, result.Count);
            } while (!result.EndOfMessage);
            if (result.MessageType == WebSocketMessageType.Close)
                break;

            var json = Encoding.UTF8.GetString(stream.ToArray());
            using var document = JsonDocument.Parse(json);
            var root = document.RootElement;
            if (!root.TryGetProperty("method", out var methodProperty))
                continue;
            var method = methodProperty.GetString();
            if (method == "Network.webSocketCreated")
            {
                var parameters = root.GetProperty("params");
                var socketUrl = parameters.GetProperty("url").GetString() ?? "";
                var requestId = parameters.GetProperty("requestId").GetString() ?? "";
                target.WebSocketUrls[requestId] = socketUrl;
                StatusChanged?.Invoke(this, $"BINODEX CONNECTED: {socketUrl}");
            }
            else if (method == "Network.webSocketFrameReceived")
            {
                var parameters = root.GetProperty("params");
                var response = parameters.GetProperty("response");
                var payload = response.TryGetProperty("payloadData", out var payloadProperty)
                    ? payloadProperty.GetString() ?? ""
                    : "";
                var requestId = parameters.TryGetProperty("requestId", out var requestProperty)
                    ? requestProperty.GetString() ?? ""
                    : "";
                var socketUrl = requestId.Length > 0 &&
                    target.WebSocketUrls.TryGetValue(requestId, out var knownUrl)
                        ? knownUrl
                        : target.WebSocketUrl;
                if (payload.Length > 0)
                    ObservedData?.Invoke(this, new BinodexObservedData(
                        socketUrl, payload, "Chrome DevTools Protocol", DateTimeOffset.UtcNow));
            }
        }
    }

    private static bool IsBinodexPage(string url, string title)
    {
        return url.Contains("binodex", StringComparison.OrdinalIgnoreCase) ||
               title.Contains("binodex", StringComparison.OrdinalIgnoreCase);
    }

    private static async Task WriteJsonAsync(HttpListenerContext context, object value)
    {
        context.Response.ContentType = "application/json";
        var json = JsonSerializer.Serialize(value);
        await WriteTextAsync(context, json);
    }

    private static async Task WriteTextAsync(HttpListenerContext context, string text)
    {
        var bytes = Encoding.UTF8.GetBytes(text);
        context.Response.ContentLength64 = bytes.Length;
        await context.Response.OutputStream.WriteAsync(bytes);
    }

    public async ValueTask DisposeAsync()
    {
        _cancellation.Cancel();
        if (_listener.IsListening)
            _listener.Stop();
        if (_serverTask is not null)
            await Task.WhenAny(_serverTask, Task.Delay(500));
        if (_discoveryTask is not null)
            await Task.WhenAny(_discoveryTask, Task.Delay(500));
        _listener.Close();
        _cancellation.Dispose();
    }

    private sealed class CdpTarget(string id, string webSocketUrl)
    {
        public string Id { get; } = id;
        public string WebSocketUrl { get; } = webSocketUrl;
        public int NextId;
        public ConcurrentDictionary<string, string> WebSocketUrls { get; } = new();
    }
}
