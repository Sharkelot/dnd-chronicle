Pod::Spec.new do |s|
  s.name = 'sg_recorder'
  s.version = '0.1.0'
  s.summary = 'Native audio recording bridge for Scribe Goblin.'
  s.description = 'Records AAC audio segments using AVAudioRecorder.'
  s.homepage = 'https://github.com/Sharkelot/scribe-goblin'
  s.license = { :type => 'PolyForm Noncommercial 1.1.0' }
  s.author = { 'Scribe Goblin' => 'Scribe Goblin' }
  s.source = { :path => '.' }
  s.source_files = 'Classes/**/*'
  s.platform = :ios, '17.0'
  s.dependency 'Flutter'
  s.swift_version = '5.0'
end
