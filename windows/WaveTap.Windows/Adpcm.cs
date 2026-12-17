using System;

namespace WaveTap.Windows;

public static class Adpcm
{
    private static readonly int[] Steps = { 7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767 };
    private static readonly int[] Shifts = { -1, -1, -1, -1, 2, 4, 6, 8 };

    public static byte[] Decode(byte[] data)
    {
        var pcm = new byte[(data.Length - 8) * 4];
        for (var c = 0; c < 2; c++)
        {
            int predictor = BitConverter.ToInt16(data, c * 4);
            int index = Math.Min((int)data[c * 4 + 2], 88);
            for (var i = 0; i < data.Length - 8; i++)
            {
                var code = (data[8 + i] >> (c * 4)) & 15;
                var step = Steps[index];
                var delta = step >> 3;
                if ((code & 4) != 0) delta += step;
                if ((code & 2) != 0) delta += step >> 1;
                if ((code & 1) != 0) delta += step >> 2;
                predictor = Math.Clamp(predictor + ((code & 8) != 0 ? -delta : delta), -32768, 32767);
                index = Math.Clamp(index + Shifts[code & 7], 0, 88);
                pcm[i * 4 + c * 2] = (byte)predictor;
                pcm[i * 4 + c * 2 + 1] = (byte)(predictor >> 8);
            }
        }
        return pcm;
    }
}
