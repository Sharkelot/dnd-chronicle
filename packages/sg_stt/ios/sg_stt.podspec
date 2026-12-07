Pod::Spec.new do |s|
  s.name             = 'sg_stt'
  s.version          = '0.1.0'
  s.summary          = 'On-device whisper.cpp transcription bridge for Scribe Goblin.'
  s.description      = 'Flutter bridge for the pinned whisper.cpp transcription engine.'
  s.homepage         = 'https://github.com/Sharkelot/scribe-goblin'
  s.license          = { :type => 'MIT' }
  s.author           = { 'Scribe Goblin' => 'owner@example.invalid' }
  s.source           = { :path => '.' }
  s.source_files     = 'Classes/**/*'
  s.dependency 'Flutter'
  s.platform = :ios, '17.0'
end
