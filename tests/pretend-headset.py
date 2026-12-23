"""A pretend Bluetooth headset for the emulator, made with Google's Bumble. Only phone-check.yml uses it.
Usage: pretend-headset.py <music|call|both> <address of the phone> <name>. Lines on stdin: connect, leave."""
import asyncio, sys, time
from bumble import a2dp, avdtp, core, hci, hfp, pairing, rfcomm
from bumble.device import Device, DeviceConfiguration
from bumble.transport import open_transport

kind, phone, name = sys.argv[1:4]
begin = time.time()
def say(*words): print(f'{time.time() - begin:6.1f}', name, *words, flush=True)

class Headset:
    link = None
    packets = 0

    def sink(self, protocol):
        say('music service opened')
        rates, info = a2dp.SbcMediaCodecInformation.SamplingFrequency, a2dp.SbcMediaCodecInformation
        sink = protocol.add_sink(avdtp.MediaCodecCapabilities(media_type=avdtp.AVDTP_AUDIO_MEDIA_TYPE,
            media_codec_type=a2dp.A2DP_SBC_CODEC_TYPE, media_codec_information=info(
                sampling_frequency=rates.SF_44100 | rates.SF_48000,
                channel_mode=info.ChannelMode.STEREO | info.ChannelMode.JOINT_STEREO | info.ChannelMode.MONO | info.ChannelMode.DUAL_CHANNEL,
                block_length=info.BlockLength.BL_4 | info.BlockLength.BL_8 | info.BlockLength.BL_12 | info.BlockLength.BL_16,
                subbands=info.Subbands.S_4 | info.Subbands.S_8,
                allocation_method=info.AllocationMethod.LOUDNESS | info.AllocationMethod.SNR,
                minimum_bitpool_value=2, maximum_bitpool_value=53)))
        for event in ('start', 'stop', 'suspend', 'configuration'): sink.on(event, lambda *_, event=event: say('music', event))
        def packet(_): self.packets += 1
        sink.on('rtp_packet', packet)

    def handsfree(self, dlc):
        say('call service opened')
        protocol = hfp.HfProtocol(dlc, self.features)
        asyncio.create_task(protocol.run())
        link = dlc.multiplexer.l2cap_channel.connection
        def request(link_type):
            say('call sound asked for')
            wide = protocol.active_codec == hfp.AudioCodec.MSBC
            chosen = hfp.ESCO_PARAMETERS[hfp.DefaultCodecParameters.ESCO_MSBC_T2 if wide else hfp.DefaultCodecParameters.ESCO_CVSD_S4]
            link.device.send_async_command(hci.HCI_Enhanced_Accept_Synchronous_Connection_Request_Command(
                bd_addr=link.peer_address, **chosen.asdict()))
        link.on('sco_request', request)
        link.on('sco_connection', lambda sco: (say('call sound on'), sco.on('disconnection', lambda *_: say('call sound off'))))

    async def connect(self):
        say('connecting')
        self.link = await self.device.connect(phone, transport=core.PhysicalTransport.BR_EDR)
        self.link.on('disconnection', lambda *_: say('gone'))
        await self.link.authenticate()
        await self.link.encrypt()
        say('paired')
        if kind != 'call':
            protocol = await avdtp.Protocol.connect(self.link)
            self.listener.set_server(self.link, protocol)
            self.sink(protocol)
        if kind != 'music':
            channel, *_ = await hfp.find_ag_sdp_record(self.link)
            self.handsfree(await (await rfcomm.Client(self.link).start()).open_dlc(channel))

    async def commands(self):
        reader = asyncio.StreamReader()
        await asyncio.get_running_loop().connect_read_pipe(lambda: asyncio.StreamReaderProtocol(reader), sys.stdin)
        while line := (await reader.readline()).decode().strip():
            try:
                if line == 'connect': await asyncio.wait_for(self.connect(), 60)
                elif line == 'leave' and self.link: await self.link.disconnect()
            except (Exception, asyncio.CancelledError) as error: say('FAILED', line, repr(error))

    async def run(self):
        async with await open_transport('android-netsim:name=' + name) as transport:
            config = DeviceConfiguration(name=name, class_of_device=0x240404, classic_enabled=True, le_enabled=False, keystore='JsonKeyStore')
            self.device = Device.from_config_with_hci(config, transport.source, transport.sink)
            records = {}
            if kind != 'call': records[0x00010001] = a2dp.make_audio_sink_service_sdp_records(0x00010001)
            if kind != 'music':
                self.features = hfp.HfConfiguration(supported_hf_features=[hfp.HfFeature.CODEC_NEGOTIATION, hfp.HfFeature.REMOTE_VOLUME_CONTROL],
                    supported_hf_indicators=[], supported_audio_codecs=[hfp.AudioCodec.CVSD, hfp.AudioCodec.MSBC])
                channel = rfcomm.Server(self.device).listen(self.handsfree)
                records[0x00010002] = hfp.make_hf_sdp_records(0x00010002, channel, self.features)
            self.device.sdp_service_records = records
            self.device.pairing_config_factory = lambda _: pairing.PairingConfig(mitm=False)
            await self.device.power_on()
            self.listener = avdtp.Listener.for_device(self.device)
            self.listener.on('connection', self.sink)
            await self.device.set_connectable(True)
            say('ready at', self.device.public_address)
            counter = asyncio.create_task(self.count())
            await self.commands()
            counter.cancel()

    async def count(self):
        before = 0
        while True:
            await asyncio.sleep(5)
            if self.packets != before: say(self.packets - before, 'music packets in 5 s')
            before = self.packets

asyncio.run(Headset().run())
