using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Windows;
using NAudio.Wave;
using NAudio.Wave.SampleProviders;
using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Networking.Sockets;

namespace WaveTap.Windows;

public partial class MainWindow : Window
{
    private const int Port = 47831;
    private CancellationTokenSource? _cts;
    private TcpListener? _listener;
    private WaveOutEvent? _output;
    private BufferedWaveProvider? _playback;
    private BufferedWaveProvider? _microphone;
    private MixingSampleProvider? _mixer;

    private static readonly Guid BluetoothId = new("7a1d3c52-9b4e-4f0a-9c61-2e8f5d0b47a9");
    private RfcommServiceProvider? _bluetooth;
    private StreamSocketListener? _bluetoothListener;

    public MainWindow()
    {
        InitializeComponent();
        var addresses = Dns.GetHostEntry(Dns.GetHostName()).AddressList
            .Where(a => a.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(a))
            .Select(a => a.ToString());
        AddressText.Text = $"Laptop IP: {string.Join(" · ", addresses)}";
    }

    private async void Start_Click(object sender, RoutedEventArgs e)
    {
        StartButton.IsEnabled = false;
        try
        {
            _cts = new CancellationTokenSource();
            var format = new WaveFormat(48000, 16, 2);
            _playback = NewBuffer(format);
            _microphone = NewBuffer(format);
            _mixer = new MixingSampleProvider(new[] { _playback.ToSampleProvider(), _microphone.ToSampleProvider() }) { ReadFully = true };
            _output = new WaveOutEvent { DesiredLatency = 100, NumberOfBuffers = 3 };
            _output.Init(_mixer.ToWaveProvider());
            _output.Play();

            _listener = new TcpListener(IPAddress.Any, Port);
            _listener.Start();
            _ = AcceptLoop(_cts.Token);
            StartButton.IsEnabled = false;
            StopButton.IsEnabled = true;
            StatusText.Text = "Receiver running. Connect your phone using the laptop IP above.";
        }
        catch (Exception ex) { StatusText.Text = $"Could not start: {ex.Message}"; StopReceiver(); }
        if (_listener != null) await StartBluetooth(_cts!.Token);
    }

    private async Task StartBluetooth(CancellationToken token)
    {
        try
        {
            var provider = await RfcommServiceProvider.CreateAsync(RfcommServiceId.FromUuid(BluetoothId));
            var listener = new StreamSocketListener();
            listener.ConnectionReceived += async (_, args) =>
            {
                Dispatcher.Invoke(() => StatusText.Text = "Phone connected over Bluetooth.");
                using var socket = args.Socket;
                await ReceiveStream(socket.InputStream.AsStreamForRead(0), token);
            };
            await listener.BindServiceNameAsync(provider.ServiceId.AsString(), SocketProtectionLevel.BluetoothEncryptionAllowNullAuthentication);
            if (token.IsCancellationRequested) { listener.Dispose(); return; }
            provider.StartAdvertising(listener, true);
            _bluetooth = provider;
            _bluetoothListener = listener;
        }
        catch (Exception ex) { StatusText.Text = $"Wi-Fi/USB ready. Bluetooth unavailable: {ex.Message}"; }
    }

    private static BufferedWaveProvider NewBuffer(WaveFormat format) => new(format)
    {
        BufferDuration = TimeSpan.FromMilliseconds(700),
        DiscardOnBufferOverflow = true
    };

    private async Task AcceptLoop(CancellationToken token)
    {
        try
        {
            while (!token.IsCancellationRequested)
            {
                var client = await _listener!.AcceptTcpClientAsync(token);
                client.NoDelay = true;
                _ = Task.Run(() => ReceiveClient(client, token), token);
                Dispatcher.Invoke(() => StatusText.Text = $"Phone connected from {client.Client.RemoteEndPoint}");
            }
        }
        catch (OperationCanceledException) { }
        catch (ObjectDisposedException) { }
        catch (Exception ex) { Dispatcher.Invoke(() => StatusText.Text = $"Receiver error: {ex.Message}"); }
    }

    private async Task ReceiveClient(TcpClient client, CancellationToken token)
    {
        using (client) await ReceiveStream(client.GetStream(), token);
    }

    private async Task ReceiveStream(Stream stream, CancellationToken token)
    {
        var header = new byte[10];
        try
        {
            while (!token.IsCancellationRequested)
            {
                if (!await ReadExact(stream, header, token)) break;
                if (header[0] != 'W' || header[1] != 'V' || header[2] != 'T' || header[3] != 'P' || header[4] != 1)
                    throw new InvalidDataException("Unrecognized WaveTap frame header.");
                var kind = header[5] & 0x7F;
                var compressed = (header[5] & 0x80) != 0;
                var length = BitConverter.ToInt32(header, 6);
                if (length <= 8 || length > 192000) throw new InvalidDataException("Invalid audio frame size.");
                var payload = new byte[length];
                if (!await ReadExact(stream, payload, token)) break;
                if (compressed) payload = Adpcm.Decode(payload);
                var target = kind switch { 1 => _playback, 2 => _microphone, _ => null };
                // Drop the backlog so the delay does not keep growing.
                if (target?.BufferedDuration.TotalMilliseconds > 300) target.ClearBuffer();
                target?.AddSamples(payload, 0, payload.Length);
                _ = Dispatcher.BeginInvoke(() =>
                {
                    if (kind == 1) PlaybackState.Text = "Receiving";
                    if (kind == 2) MicState.Text = "Receiving";
                });
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception ex) { _ = Dispatcher.BeginInvoke(() => StatusText.Text = $"Phone stream ended: {ex.Message}"); }
        _ = Dispatcher.BeginInvoke(() => { PlaybackState.Text = "Waiting"; MicState.Text = "Waiting"; });
    }

    private static async Task<bool> ReadExact(Stream stream, byte[] buffer, CancellationToken token)
    {
        var offset = 0;
        while (offset < buffer.Length)
        {
            var read = await stream.ReadAsync(buffer.AsMemory(offset, buffer.Length - offset), token);
            if (read == 0) return false;
            offset += read;
        }
        return true;
    }

    private void Stop_Click(object sender, RoutedEventArgs e) => StopReceiver();

    private void StopReceiver()
    {
        _cts?.Cancel();
        _listener?.Stop(); _listener = null;
        _bluetooth?.StopAdvertising(); _bluetooth = null;
        _bluetoothListener?.Dispose(); _bluetoothListener = null;
        _output?.Stop(); _output?.Dispose(); _output = null;
        _cts?.Dispose(); _cts = null;
        StartButton.IsEnabled = true; StopButton.IsEnabled = false;
        PlaybackState.Text = "Waiting"; MicState.Text = "Waiting";
        StatusText.Text = "Receiver stopped.";
    }

    protected override void OnClosed(EventArgs e) { StopReceiver(); base.OnClosed(e); }
}
